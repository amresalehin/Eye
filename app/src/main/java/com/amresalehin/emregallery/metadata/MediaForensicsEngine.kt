package com.amresalehin.emregallery.metadata

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color
import android.net.Uri
import com.amresalehin.emregallery.data.MediaItem
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import java.io.DataInputStream
import java.security.MessageDigest
import java.util.Locale
import java.util.zip.Inflater
import kotlin.math.abs

data class AiGenerationMetadata(
    val tool: String, // e.g. "Automatic1111 / Stable Diffusion", "ComfyUI", "NovelAI", "Midjourney"
    val prompt: String,
    val negativePrompt: String = "",
    val model: String = "",
    val seed: String = "",
    val sampler: String = "",
    val steps: String = "",
    val cfgScale: String = "",
    val rawParameters: String = ""
)

data class MediaForensicsReport(
    val mediaUri: String,
    val sha256: String,
    val previousRecordedSha256: String?,
    val integrityStatus: String, // "First Verified", "Intact (Matches Ledger)", "Modified (Hash Mismatch!)"
    val aiGeneration: AiGenerationMetadata?,
    val elaMeanDiff: Float,
    val elaMaxDiff: Int,
    val elaSuspicionLevel: String,
    val elaHeatmap: Bitmap?
)

/**
 * Expanded Media Forensics & AI-Provenance Inspector:
 * 1. Parses PNG `tEXt` / `iTXt` / `zTXt` chunks for Stable Diffusion, ComfyUI, Automatic1111, and NovelAI generation parameters
 * 2. Computes Error Level Analysis (ELA) heatmap by re-saving at JPEG Q=90 and amplifying absolute RGB error
 * 3. Maintains a local SHA-256 tamper-evident integrity ledger per media URI
 */
object MediaForensicsEngine {
    private const val PREFS_LEDGER = "eye_forensics_sha256_ledger"

    suspend fun analyze(context: Context, item: MediaItem): MediaForensicsReport = withContext(Dispatchers.IO) {
        val uri = Uri.parse(item.uri)
        val rawBytes = runCatching {
            context.contentResolver.openInputStream(uri)?.use { it.readBytes() }
        }.getOrNull() ?: ByteArray(0)

        val sha256 = computeSha256(rawBytes)
        val prefs = context.getSharedPreferences(PREFS_LEDGER, Context.MODE_PRIVATE)
        val prevHash = prefs.getString(item.uri, null)
        val integrityStatus = when {
            prevHash == null -> {
                prefs.edit().putString(item.uri, sha256).apply()
                "Verified & Recorded in Local Ledger"
            }
            prevHash == sha256 -> "Intact · Matches Recorded SHA-256"
            else -> "Modified · Hash Differs From Recorded Snapshot"
        }

        val aiMeta = if (!item.isVideo && rawBytes.size > 16) {
            parseAiGenerationChunks(rawBytes)
        } else {
            null
        }

        val elaResult = if (!item.isVideo && rawBytes.isNotEmpty()) {
            computeElaHeatmap(rawBytes)
        } else {
            Triple(0f, 0, null)
        }

        val suspicion = when {
            item.isVideo -> "N/A (Video)"
            elaResult.first < 4.5f -> "Low variance (uniform compression)"
            elaResult.first < 11.0f -> "Moderate variance (typical camera / light edit)"
            else -> "Elevated error variance (check bright edges/splices)"
        }

        MediaForensicsReport(
            mediaUri = item.uri,
            sha256 = sha256,
            previousRecordedSha256 = prevHash,
            integrityStatus = integrityStatus,
            aiGeneration = aiMeta,
            elaMeanDiff = elaResult.first,
            elaMaxDiff = elaResult.second,
            elaSuspicionLevel = suspicion,
            elaHeatmap = elaResult.third
        )
    }

    private fun computeSha256(bytes: ByteArray): String {
        val md = MessageDigest.getInstance("SHA-256")
        val digest = md.digest(bytes)
        return digest.joinToString("") { "%02x".format(Locale.US, it) }
    }

    private fun computeElaHeatmap(rawBytes: ByteArray): Triple<Float, Int, Bitmap?> {
        return runCatching {
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeByteArray(rawBytes, 0, rawBytes.size, bounds)
            var sample = 1
            while (bounds.outWidth / sample > 640 || bounds.outHeight / sample > 640) sample *= 2
            val opts = BitmapFactory.Options().apply {
                inSampleSize = sample
                inPreferredConfig = Bitmap.Config.ARGB_8888
            }
            val orig = BitmapFactory.decodeByteArray(rawBytes, 0, rawBytes.size, opts)
                ?: return Triple(0f, 0, null)

            val recompressedBytes = ByteArrayOutputStream().use { bos ->
                orig.compress(Bitmap.CompressFormat.JPEG, 90, bos)
                bos.toByteArray()
            }
            val recomp = BitmapFactory.decodeByteArray(recompressedBytes, 0, recompressedBytes.size, BitmapFactory.Options().apply {
                inPreferredConfig = Bitmap.Config.ARGB_8888
            }) ?: run {
                orig.recycle()
                return Triple(0f, 0, null)
            }

            val w = minOf(orig.width, recomp.width)
            val h = minOf(orig.height, recomp.height)
            val pOrig = IntArray(w * h)
            val pRec = IntArray(w * h)
            orig.getPixels(pOrig, 0, w, 0, 0, w, h)
            recomp.getPixels(pRec, 0, w, 0, 0, w, h)
            orig.recycle()
            recomp.recycle()

            val outPixels = IntArray(w * h)
            var sumDiff = 0.0
            var maxDiff = 0
            val scale = 12
            for (i in outPixels.indices) {
                val a = pOrig[i]
                val b = pRec[i]
                val dr = abs(((a shr 16) and 0xFF) - ((b shr 16) and 0xFF))
                val dg = abs(((a shr 8) and 0xFF) - ((b shr 8) and 0xFF))
                val db = abs((a and 0xFF) - (b and 0xFF))
                val avg = (dr + dg + db) / 3f
                sumDiff += avg
                val peak = maxOf(dr, dg, db)
                if (peak > maxDiff) maxDiff = peak
                outPixels[i] = Color.rgb(
                    (dr * scale).coerceIn(0, 255),
                    (dg * scale).coerceIn(0, 255),
                    (db * scale).coerceIn(0, 255)
                )
            }
            val heatmap = Bitmap.createBitmap(outPixels, w, h, Bitmap.Config.ARGB_8888)
            val meanDiff = (sumDiff / maxOf(1, outPixels.size)).toFloat()
            Triple(meanDiff, maxDiff, heatmap)
        }.getOrDefault(Triple(0f, 0, null))
    }

    /**
     * Parses PNG `tEXt`, `iTXt`, and `zTXt` chunks for AI generation recipes.
     */
    fun parseAiGenerationChunks(bytes: ByteArray): AiGenerationMetadata? {
        // Verify PNG magic signature: 89 50 4E 47 0D 0A 1A 0A
        if (bytes.size < 24 ||
            bytes[0] != 0x89.toByte() || bytes[1] != 0x50.toByte() ||
            bytes[2] != 0x4E.toByte() || bytes[3] != 0x47.toByte()
        ) {
            return null
        }

        val chunks = LinkedHashMap<String, String>()
        runCatching {
            val dis = DataInputStream(bytes.inputStream())
            dis.skipBytes(8)
            while (dis.available() >= 12) {
                val length = dis.readInt()
                if (length < 0 || length > 4 * 1024 * 1024 || length > dis.available()) break
                val typeBytes = ByteArray(4)
                dis.readFully(typeBytes)
                val type = String(typeBytes, Charsets.ISO_8859_1)
                val data = ByteArray(length)
                dis.readFully(data)
                dis.skipBytes(4) // CRC

                when (type) {
                    "tEXt" -> {
                        val nul = data.indexOf(0.toByte())
                        if (nul > 0) {
                            val key = String(data, 0, nul, Charsets.ISO_8859_1)
                            val value = String(data, nul + 1, data.size - nul - 1, Charsets.ISO_8859_1)
                            chunks[key] = value
                        }
                    }
                    "zTXt" -> {
                        val nul = data.indexOf(0.toByte())
                        if (nul > 0 && nul + 2 < data.size) {
                            val key = String(data, 0, nul, Charsets.ISO_8859_1)
                            val inflated = inflateZlib(data, nul + 2, data.size - nul - 2)
                            if (inflated != null) chunks[key] = inflated
                        }
                    }
                    "iTXt" -> {
                        val nul = data.indexOf(0.toByte())
                        if (nul > 0 && nul + 5 < data.size) {
                            val key = String(data, 0, nul, Charsets.UTF_8)
                            val compressed = data[nul + 1].toInt() == 1
                            // Skip compression flag (1), method (1), language tag (nul), translated keyword (nul)
                            var cursor = nul + 3
                            while (cursor < data.size && data[cursor] != 0.toByte()) cursor++
                            cursor++
                            while (cursor < data.size && data[cursor] != 0.toByte()) cursor++
                            cursor++
                            if (cursor < data.size) {
                                val text = if (compressed) {
                                    inflateZlib(data, cursor, data.size - cursor)
                                } else {
                                    String(data, cursor, data.size - cursor, Charsets.UTF_8)
                                }
                                if (text != null) chunks[key] = text
                            }
                        }
                    }
                    "IEND" -> break
                }
            }
        }

        // Automatic1111 / Forge / SD.Next `parameters` chunk
        chunks["parameters"]?.let { raw ->
            val lines = raw.lines()
            val negIdx = lines.indexOfFirst { it.startsWith("Negative prompt:", ignoreCase = true) }
            val stepsIdx = lines.indexOfFirst { it.contains("Steps:") && it.contains("Sampler:") }
            val prompt = when {
                negIdx > 0 -> lines.take(negIdx).joinToString("\n").trim()
                stepsIdx > 0 -> lines.take(stepsIdx).joinToString("\n").trim()
                else -> raw.take(600).trim()
            }
            val negative = if (negIdx >= 0) {
                val end = if (stepsIdx > negIdx) stepsIdx else lines.size
                lines.subList(negIdx, end).joinToString("\n").removePrefix("Negative prompt:").trim()
            } else ""
            val metaLine = if (stepsIdx >= 0) lines[stepsIdx] else ""
            return AiGenerationMetadata(
                tool = "Stable Diffusion / Automatic1111",
                prompt = prompt,
                negativePrompt = negative,
                model = extractParam(metaLine, "Model"),
                seed = extractParam(metaLine, "Seed"),
                sampler = extractParam(metaLine, "Sampler"),
                steps = extractParam(metaLine, "Steps"),
                cfgScale = extractParam(metaLine, "CFG scale"),
                rawParameters = raw
            )
        }

        // ComfyUI `prompt` or `workflow` JSON chunk
        if (chunks.containsKey("prompt") || chunks.containsKey("workflow")) {
            val raw = chunks["prompt"] ?: chunks["workflow"].orEmpty()
            return AiGenerationMetadata(
                tool = "ComfyUI Workflow",
                prompt = raw.take(600),
                rawParameters = raw
            )
        }

        // NovelAI / Midjourney `Description` + `Comment`
        if (chunks["Software"]?.contains("NovelAI", ignoreCase = true) == true || chunks.containsKey("Description")) {
            val desc = chunks["Description"].orEmpty()
            val software = chunks["Software"] ?: "AI Generator"
            if (desc.isNotBlank()) {
                return AiGenerationMetadata(
                    tool = software,
                    prompt = desc,
                    rawParameters = chunks["Comment"] ?: desc
                )
            }
        }
        return null
    }

    private fun extractParam(line: String, key: String): String {
        val regex = Regex("""$key:\s*([^,\n]+)""", RegexOption.IGNORE_CASE)
        return regex.find(line)?.groupValues?.getOrNull(1)?.trim().orEmpty()
    }

    private fun inflateZlib(data: ByteArray, offset: Int, length: Int): String? {
        return runCatching {
            val inflater = Inflater()
            inflater.setInput(data, offset, length)
            val out = ByteArrayOutputStream()
            val buf = ByteArray(4096)
            while (!inflater.finished()) {
                val count = inflater.inflate(buf)
                if (count <= 0) break
                out.write(buf, 0, count)
            }
            inflater.end()
            out.toString(Charsets.UTF_8.name())
        }.getOrNull()
    }
}

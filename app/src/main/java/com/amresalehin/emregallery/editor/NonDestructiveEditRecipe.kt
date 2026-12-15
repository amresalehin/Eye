package com.amresalehin.emregallery.editor

import android.content.ContentValues
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ColorMatrix
import android.graphics.ColorMatrixColorFilter
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Path
import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import android.media.MediaMuxer
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream
import java.nio.ByteBuffer
import java.security.MessageDigest

data class MarkupStroke(
    val colorArgb: Int,
    val widthNormalized: Float,
    val points: List<Pair<Float, Float>>
)

data class NonDestructiveEditRecipe(
    val mediaUri: String,
    val rotationDegrees: Int = 0,          // 0, 90, 180, 270
    val flipHorizontal: Boolean = false,
    val brightness: Float = 0f,            // -100f..100f
    val contrast: Float = 1f,              // 0.5f..2.0f
    val saturation: Float = 1f,            // 0f..2.0f
    val cropLeft: Float = 0f,              // 0f..1f
    val cropTop: Float = 0f,
    val cropRight: Float = 1f,
    val cropBottom: Float = 1f,
    val strokes: List<MarkupStroke> = emptyList(),
    val updatedAtMs: Long = System.currentTimeMillis()
) {
    val isIdentity: Boolean
        get() = rotationDegrees % 360 == 0 && !flipHorizontal &&
            brightness == 0f && contrast == 1f && saturation == 1f &&
            cropLeft == 0f && cropTop == 0f && cropRight == 1f && cropBottom == 1f &&
            strokes.isEmpty()

    fun toJson(): String {
        val obj = JSONObject().apply {
            put("uri", mediaUri)
            put("rot", rotationDegrees)
            put("flipH", flipHorizontal)
            put("bright", brightness.toDouble())
            put("contrast", contrast.toDouble())
            put("sat", saturation.toDouble())
            put("cl", cropLeft.toDouble())
            put("ct", cropTop.toDouble())
            put("cr", cropRight.toDouble())
            put("cb", cropBottom.toDouble())
            put("updatedAt", updatedAtMs)
            val arr = JSONArray()
            for (s in strokes) {
                val pts = JSONArray()
                for ((x, y) in s.points) {
                    pts.put(JSONArray().put(x.toDouble()).put(y.toDouble()))
                }
                arr.put(
                    JSONObject().apply {
                        put("c", s.colorArgb)
                        put("w", s.widthNormalized.toDouble())
                        put("p", pts)
                    }
                )
            }
            put("strokes", arr)
        }
        return obj.toString()
    }

    companion object {
        fun fromJson(raw: String): NonDestructiveEditRecipe? = runCatching {
            val obj = JSONObject(raw)
            val strokesArr = obj.optJSONArray("strokes") ?: JSONArray()
            val strokes = buildList(strokesArr.length()) {
                for (i in 0 until strokesArr.length()) {
                    val sObj = strokesArr.optJSONObject(i) ?: continue
                    val ptsArr = sObj.optJSONArray("p") ?: continue
                    val pts = buildList(ptsArr.length()) {
                        for (j in 0 until ptsArr.length()) {
                            val pair = ptsArr.optJSONArray(j) ?: continue
                            if (pair.length() >= 2) {
                                add(pair.optDouble(0, 0.0).toFloat() to pair.optDouble(1, 0.0).toFloat())
                            }
                        }
                    }
                    add(
                        MarkupStroke(
                            colorArgb = sObj.optInt("c", Color.RED),
                            widthNormalized = sObj.optDouble("w", 0.008).toFloat(),
                            points = pts
                        )
                    )
                }
            }
            NonDestructiveEditRecipe(
                mediaUri = obj.optString("uri", ""),
                rotationDegrees = obj.optInt("rot", 0),
                flipHorizontal = obj.optBoolean("flipH", false),
                brightness = obj.optDouble("bright", 0.0).toFloat(),
                contrast = obj.optDouble("contrast", 1.0).toFloat(),
                saturation = obj.optDouble("sat", 1.0).toFloat(),
                cropLeft = obj.optDouble("cl", 0.0).toFloat(),
                cropTop = obj.optDouble("ct", 0.0).toFloat(),
                cropRight = obj.optDouble("cr", 1.0).toFloat(),
                cropBottom = obj.optDouble("cb", 1.0).toFloat(),
                strokes = strokes,
                updatedAtMs = obj.optLong("updatedAt", System.currentTimeMillis())
            )
        }.getOrNull()
    }
}

/**
 * Non-Destructive Photo & Video Quick-Edit Engine:
 * - Persists sidecar JSON edit recipes without touching the original file
 * - Renders adjusted/cropped/annotated photos and saves a new copy to MediaStore
 * - Performs lossless video trimming using Android MediaExtractor + MediaMuxer
 */
object MediaEditEngine {

    private fun recipeFile(context: Context, mediaUri: String): File {
        val dir = File(context.filesDir, "edit_recipes").apply { mkdirs() }
        val hash = MessageDigest.getInstance("SHA-256")
            .digest(mediaUri.toByteArray(Charsets.UTF_8))
            .take(12)
            .joinToString("") { "%02x".format(it) }
        return File(dir, "$hash.recipe.json")
    }

    fun loadRecipe(context: Context, mediaUri: String): NonDestructiveEditRecipe {
        val file = recipeFile(context, mediaUri)
        if (!file.isFile) return NonDestructiveEditRecipe(mediaUri = mediaUri)
        return runCatching { NonDestructiveEditRecipe.fromJson(file.readText()) }.getOrNull()
            ?: NonDestructiveEditRecipe(mediaUri = mediaUri)
    }

    fun saveRecipe(context: Context, recipe: NonDestructiveEditRecipe) {
        val file = recipeFile(context, recipe.mediaUri)
        if (recipe.isIdentity) {
            runCatching { file.delete() }
        } else {
            runCatching { file.writeText(recipe.toJson()) }
        }
    }

    fun applyRecipeToBitmap(source: Bitmap, recipe: NonDestructiveEditRecipe): Bitmap {
        // 1. Crop
        val cw = source.width
        val ch = source.height
        val x0 = (recipe.cropLeft.coerceIn(0f, 0.95f) * cw).toInt()
        val y0 = (recipe.cropTop.coerceIn(0f, 0.95f) * ch).toInt()
        val x1 = (recipe.cropRight.coerceIn(recipe.cropLeft + 0.05f, 1f) * cw).toInt().coerceAtMost(cw)
        val y1 = (recipe.cropBottom.coerceIn(recipe.cropTop + 0.05f, 1f) * ch).toInt().coerceAtMost(ch)
        val cropped = Bitmap.createBitmap(source, x0, y0, (x1 - x0).coerceAtLeast(1), (y1 - y0).coerceAtLeast(1))

        // 2. Rotate & Flip
        val matrix = Matrix().apply {
            if (recipe.rotationDegrees % 360 != 0) postRotate((recipe.rotationDegrees % 360).toFloat())
            if (recipe.flipHorizontal) postScale(-1f, 1f)
        }
        val transformed = Bitmap.createBitmap(cropped, 0, 0, cropped.width, cropped.height, matrix, true)
        if (transformed !== cropped) cropped.recycle()

        // 3. Color adjustments (brightness, contrast, saturation) + freehand markup
        val out = Bitmap.createBitmap(transformed.width, transformed.height, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(out)
        val colorPaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
        val satMatrix = ColorMatrix().apply { setSaturation(recipe.saturation) }
        val c = recipe.contrast
        val t = (-0.5f * c + 0.5f) * 255f + recipe.brightness
        val bcMatrix = ColorMatrix(
            floatArrayOf(
                c, 0f, 0f, 0f, t,
                0f, c, 0f, 0f, t,
                0f, 0f, c, 0f, t,
                0f, 0f, 0f, 1f, 0f
            )
        )
        satMatrix.postConcat(bcMatrix)
        colorPaint.colorFilter = ColorMatrixColorFilter(satMatrix)
        canvas.drawBitmap(transformed, 0f, 0f, colorPaint)
        transformed.recycle()

        // Draw markup strokes
        for (stroke in recipe.strokes) {
            if (stroke.points.size < 2) continue
            val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = stroke.colorArgb
                style = Paint.Style.STROKE
                strokeCap = Paint.Cap.ROUND
                strokeJoin = Paint.Join.ROUND
                strokeWidth = (stroke.widthNormalized * minOf(out.width, out.height)).coerceAtLeast(3f)
            }
            val path = Path()
            val first = stroke.points.first()
            path.moveTo(first.first * out.width, first.second * out.height)
            for (i in 1 until stroke.points.size) {
                val p = stroke.points[i]
                path.lineTo(p.first * out.width, p.second * out.height)
            }
            canvas.drawPath(path, paint)
        }
        return out
    }

    suspend fun exportEditedPhoto(
        context: Context,
        mediaUri: String,
        originalName: String,
        recipe: NonDestructiveEditRecipe
    ): Result<Uri> = withContext(Dispatchers.IO) {
        runCatching {
            saveRecipe(context, recipe)
            val raw = context.contentResolver.openInputStream(Uri.parse(mediaUri))?.use {
                BitmapFactory.decodeStream(it)
            } ?: error("Could not decode source image")
            val rendered = try {
                applyRecipeToBitmap(raw, recipe)
            } finally {
                raw.recycle()
            }
            val base = originalName.substringBeforeLast('.', "edited")
            val outName = "${base}_edit_${System.currentTimeMillis()}.jpg"
            try {
                val values = ContentValues().apply {
                    put(MediaStore.Images.Media.DISPLAY_NAME, outName)
                    put(MediaStore.Images.Media.MIME_TYPE, "image/jpeg")
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                        put(MediaStore.Images.Media.RELATIVE_PATH, "${Environment.DIRECTORY_PICTURES}/EmreGalleryEdits")
                        put(MediaStore.Images.Media.IS_PENDING, 1)
                    }
                }
                val destUri = context.contentResolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values)
                    ?: error("Unable to create MediaStore entry")
                context.contentResolver.openOutputStream(destUri)?.use { os ->
                    rendered.compress(Bitmap.CompressFormat.JPEG, 94, os)
                } ?: error("Unable to open MediaStore output stream")
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                    val done = ContentValues().apply { put(MediaStore.Images.Media.IS_PENDING, 0) }
                    context.contentResolver.update(destUri, done, null, null)
                }
                destUri
            } finally {
                rendered.recycle()
            }
        }
    }

    /**
     * Lossless video trim (keyframe-aligned remux via MediaExtractor + MediaMuxer, zero re-encoding).
     */
    suspend fun trimVideoLossless(
        context: Context,
        mediaUri: String,
        originalName: String,
        startMs: Long,
        endMs: Long
    ): Result<File> = withContext(Dispatchers.IO) {
        runCatching {
            require(endMs > startMs) { "End time must be after start time." }
            val outDir = File(
                Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_MOVIES),
                "EmreGalleryEdits"
            ).apply { mkdirs() }
            val base = originalName.substringBeforeLast('.', "clip").replace(Regex("[^a-zA-Z0-9._-]"), "_")
            val outFile = File(outDir, "${base}_trim_${System.currentTimeMillis()}.mp4")

            val extractor = MediaExtractor()
            val muxer = MediaMuxer(outFile.absolutePath, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)
            try {
                extractor.setDataSource(context, Uri.parse(mediaUri), null)
                val trackIndexMap = HashMap<Int, Int>()
                var maxBufSize = 256 * 1024
                for (i in 0 until extractor.trackCount) {
                    val format = extractor.getTrackFormat(i)
                    val mime = format.getString(MediaFormat.KEY_MIME) ?: continue
                    if (mime.startsWith("video/") || mime.startsWith("audio/")) {
                        extractor.selectTrack(i)
                        val dstTrack = muxer.addTrack(format)
                        trackIndexMap[i] = dstTrack
                        if (format.containsKey(MediaFormat.KEY_MAX_INPUT_SIZE)) {
                            maxBufSize = maxOf(maxBufSize, format.getInteger(MediaFormat.KEY_MAX_INPUT_SIZE))
                        }
                    }
                }
                require(trackIndexMap.isNotEmpty()) { "No video/audio tracks found." }
                muxer.start()

                val startUs = startMs * 1000L
                val endUs = endMs * 1000L
                extractor.seekTo(startUs, MediaExtractor.SEEK_TO_CLOSEST_SYNC)

                val buffer = ByteBuffer.allocate(maxBufSize)
                val info = MediaCodec.BufferInfo()
                var baseTimeUs = -1L

                while (true) {
                    info.offset = 0
                    info.size = extractor.readSampleData(buffer, 0)
                    if (info.size < 0) break
                    val sampleTime = extractor.sampleTime
                    if (sampleTime > endUs) break
                    if (sampleTime >= startUs) {
                        if (baseTimeUs < 0L) baseTimeUs = sampleTime
                        info.presentationTimeUs = (sampleTime - baseTimeUs).coerceAtLeast(0L)
                        info.flags = extractor.sampleFlags
                        val dstTrack = trackIndexMap[extractor.sampleTrackIndex]
                        if (dstTrack != null) {
                            muxer.writeSampleData(dstTrack, buffer, info)
                        }
                    }
                    extractor.advance()
                }
                muxer.stop()
            } finally {
                runCatching { muxer.release() }
                runCatching { extractor.release() }
            }
            outFile
        }
    }
}

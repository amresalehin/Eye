package com.amresalehin.emregallery.metadata

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.RectF
import android.net.Uri
import androidx.core.content.FileProvider
import androidx.exifinterface.media.ExifInterface
import com.amresalehin.emregallery.data.MediaItem
import com.amresalehin.emregallery.face.BuffaloLFaceEngine
import com.amresalehin.emregallery.face.FaceClusterStore
import com.amresalehin.emregallery.ocr.OcrResultStore
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream

enum class RedactionKind(val label: String) {
    FACE("Face"),
    EMAIL("Email"),
    PHONE("Phone"),
    CARD_OR_ID("Card / ID"),
    CUSTOM("Custom")
}

enum class RedactionStyle(val label: String) {
    PIXELATE("Pixelate"),
    SOLID_BLACK("Solid Black"),
    FROSTED_WHITE("Frosted")
}

data class RedactionRegion(
    val id: String,
    val label: String,
    val kind: RedactionKind,
    val normalizedRect: RectF, // [0f..1f] in upright image coordinates
    val enabled: Boolean = true
)

/**
 * One-Tap Smart Redaction Engine:
 * Automatically detects sensitive regions from existing on-device indexes:
 * 1. Face bounding boxes from [FaceClusterStore]
 * 2. Sensitive PII text polygons (emails, phone numbers, credit cards, national IDs)
 *    from [OcrResultStore]
 * Renders selected redactions onto a clean copy, strips all EXIF/XMP/IPTC metadata,
 * and returns a shareable `FileProvider` URI.
 */
object SmartRedactionEngine {

    private val EMAIL_REGEX = Regex("""[A-Za-z0-9._%+-]+@[A-Za-z0-9.-]+\.[A-Za-z]{2,}""")
    private val PHONE_REGEX = Regex("""(\+?\d{1,3}[\s.-]?)?(\(?\d{3,4}\)?[\s.-]?)?\d{3,4}[\s.-]?\d{4}""")
    private val CARD_OR_ID_REGEX = Regex("""\b(?:\d[ -]*?){12,19}\b|\b\d{3}-\d{2}-\d{4}\b|\b[A-Z]{5}\d{4}[A-Z]\b""")

    suspend fun detectRegions(context: Context, item: MediaItem): List<RedactionRegion> = withContext(Dispatchers.IO) {
        if (item.isVideo) return@withContext emptyList()
        val regions = mutableListOf<RedactionRegion>()

        // 1. Detected faces
        val faceStore = FaceClusterStore(context)
        val faces = runCatching {
            faceStore.facesForMedia(item.uri, BuffaloLFaceEngine.ENGINE_ID)
        }.getOrDefault(emptyList())
        faces.forEachIndexed { idx, face ->
            val bounds = runCatching {
                faceStore.getFaceBounds(item.uri, face.faceIndex, BuffaloLFaceEngine.ENGINE_ID)
            }.getOrNull()
            if (bounds != null && bounds.width() > 0f && bounds.height() > 0f) {
                val label = face.displayName.ifBlank { "Face #${idx + 1}" }
                regions.add(
                    RedactionRegion(
                        id = "face_${face.faceIndex}",
                        label = label,
                        kind = RedactionKind.FACE,
                        normalizedRect = RectF(
                            bounds.left.coerceIn(0f, 1f),
                            bounds.top.coerceIn(0f, 1f),
                            bounds.right.coerceIn(0f, 1f),
                            bounds.bottom.coerceIn(0f, 1f)
                        ),
                        enabled = true
                    )
                )
            }
        }

        // 2. Sensitive OCR text boxes
        val ocrResults = runCatching {
            OcrResultStore.get(context).readForMedia(item.uri)
        }.getOrDefault(emptyList())
        var piiIdx = 0
        for (langRes in ocrResults) {
            for (box in langRes.boxes) {
                if (!box.isValid) continue
                val text = box.text.trim()
                val kind = when {
                    EMAIL_REGEX.containsMatchIn(text) -> RedactionKind.EMAIL
                    CARD_OR_ID_REGEX.containsMatchIn(text) -> RedactionKind.CARD_OR_ID
                    PHONE_REGEX.containsMatchIn(text) -> RedactionKind.PHONE
                    else -> null
                } ?: continue

                val minX = box.points.minOf { it.x }.coerceIn(0f, 1f)
                val maxX = box.points.maxOf { it.x }.coerceIn(0f, 1f)
                val minY = box.points.minOf { it.y }.coerceIn(0f, 1f)
                val maxY = box.points.maxOf { it.y }.coerceIn(0f, 1f)
                if (maxX <= minX || maxY <= minY) continue
                piiIdx++
                val preview = if (text.length > 20) text.take(18) + "…" else text
                regions.add(
                    RedactionRegion(
                        id = "pii_$piiIdx",
                        label = "${kind.label}: $preview",
                        kind = kind,
                        normalizedRect = RectF(minX, minY, maxX, maxY),
                        enabled = true
                    )
                )
            }
        }
        regions
    }

    /**
     * Applies all enabled [regions] using [style], strips metadata, saves to
     * `cacheDir/privacy_share/`, and returns a shareable `FileProvider` URI.
     */
    suspend fun renderRedactedShareUri(
        context: Context,
        item: MediaItem,
        regions: List<RedactionRegion>,
        style: RedactionStyle = RedactionStyle.PIXELATE,
        stripMetadata: Boolean = true
    ): Uri? = withContext(Dispatchers.IO) {
        if (item.isVideo) return@withContext null
        val sourceBitmap = decodeOrientedBitmap(context, item.uri) ?: return@withContext null
        val mutable = sourceBitmap.copy(Bitmap.Config.ARGB_8888, true)
        if (mutable !== sourceBitmap) sourceBitmap.recycle()

        try {
            val canvas = Canvas(mutable)
            val w = mutable.width.toFloat()
            val h = mutable.height.toFloat()
            val activeRegions = regions.filter { it.enabled }

            for (region in activeRegions) {
                val r = RectF(
                    (region.normalizedRect.left * w).coerceIn(0f, w),
                    (region.normalizedRect.top * h).coerceIn(0f, h),
                    (region.normalizedRect.right * w).coerceIn(0f, w),
                    (region.normalizedRect.bottom * h).coerceIn(0f, h)
                )
                if (r.width() < 2f || r.height() < 2f) continue
                when (style) {
                    RedactionStyle.SOLID_BLACK -> {
                        val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                            color = Color.BLACK
                            this.style = Paint.Style.FILL
                        }
                        canvas.drawRoundRect(r, 8f, 8f, paint)
                    }
                    RedactionStyle.FROSTED_WHITE -> {
                        val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                            color = Color.argb(242, 235, 235, 238)
                            this.style = Paint.Style.FILL
                        }
                        canvas.drawRoundRect(r, 10f, 10f, paint)
                    }
                    RedactionStyle.PIXELATE -> {
                        applyPixelation(mutable, r)
                    }
                }
            }

            val shareDir = File(context.cacheDir, "privacy_share").apply { mkdirs() }
            val safeBase = item.name.substringBeforeLast('.', "image").replace(Regex("[^a-zA-Z0-9._-]"), "_")
            val outFile = File(shareDir, "redacted_${System.currentTimeMillis()}_$safeBase.jpg")
            FileOutputStream(outFile).use { fos ->
                mutable.compress(Bitmap.CompressFormat.JPEG, 92, fos)
            }
            // Note: fresh JPEG encode already omits all EXIF, GPS, XMP, and IPTC metadata.
            if (!stripMetadata) {
                runCatching {
                    val srcExif = context.contentResolver.openInputStream(Uri.parse(item.uri))?.use { ExifInterface(it) }
                    val dstExif = ExifInterface(outFile.absolutePath)
                    srcExif?.getAttribute(ExifInterface.TAG_DATETIME_ORIGINAL)?.let {
                        dstExif.setAttribute(ExifInterface.TAG_DATETIME_ORIGINAL, it)
                    }
                    dstExif.saveAttributes()
                }
            }
            FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", outFile)
        } finally {
            mutable.recycle()
        }
    }

    private fun applyPixelation(bitmap: Bitmap, rect: RectF) {
        val left = rect.left.toInt().coerceIn(0, bitmap.width - 1)
        val top = rect.top.toInt().coerceIn(0, bitmap.height - 1)
        val right = rect.right.toInt().coerceIn(left + 1, bitmap.width)
        val bottom = rect.bottom.toInt().coerceIn(top + 1, bitmap.height)
        val blockSize = (minOf(right - left, bottom - top) / 8).coerceIn(10, 36)

        var y = top
        while (y < bottom) {
            val bh = minOf(blockSize, bottom - y)
            var x = left
            while (x < right) {
                val bw = minOf(blockSize, right - x)
                var rSum = 0L
                var gSum = 0L
                var bSum = 0L
                var count = 0
                for (py in y until y + bh) {
                    for (px in x until x + bw) {
                        val p = bitmap.getPixel(px, py)
                        rSum += (p shr 16) and 0xFF
                        gSum += (p shr 8) and 0xFF
                        bSum += p and 0xFF
                        count++
                    }
                }
                if (count > 0) {
                    val avg = Color.rgb((rSum / count).toInt(), (gSum / count).toInt(), (bSum / count).toInt())
                    for (py in y until y + bh) {
                        for (px in x until x + bw) {
                            bitmap.setPixel(px, py, avg)
                        }
                    }
                }
                x += blockSize
            }
            y += blockSize
        }
    }

    private fun decodeOrientedBitmap(context: Context, uriString: String): Bitmap? {
        val uri = Uri.parse(uriString)
        val orientation = runCatching {
            context.contentResolver.openInputStream(uri)?.use {
                ExifInterface(it).getAttributeInt(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL)
            }
        }.getOrDefault(ExifInterface.ORIENTATION_NORMAL) ?: ExifInterface.ORIENTATION_NORMAL

        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        context.contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, bounds) }
        var sample = 1
        while (bounds.outWidth / sample > 2400 || bounds.outHeight / sample > 2400) sample *= 2
        val opts = BitmapFactory.Options().apply {
            inSampleSize = sample
            inPreferredConfig = Bitmap.Config.ARGB_8888
        }
        val raw = context.contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, opts) }
            ?: return null
        val matrix = Matrix()
        when (orientation) {
            ExifInterface.ORIENTATION_ROTATE_90 -> matrix.postRotate(90f)
            ExifInterface.ORIENTATION_ROTATE_180 -> matrix.postRotate(180f)
            ExifInterface.ORIENTATION_ROTATE_270 -> matrix.postRotate(270f)
            ExifInterface.ORIENTATION_FLIP_HORIZONTAL -> matrix.postScale(-1f, 1f)
            ExifInterface.ORIENTATION_FLIP_VERTICAL -> matrix.postScale(1f, -1f)
            else -> return raw
        }
        val rotated = Bitmap.createBitmap(raw, 0, 0, raw.width, raw.height, matrix, true)
        if (rotated !== raw) raw.recycle()
        return rotated
    }
}

package com.amresalehin.emregallery.data

import android.content.ContentValues
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color
import android.net.Uri
import android.util.LruCache
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import java.util.Locale
import kotlin.math.abs

data class DominantColorSwatch(
    val argb: Int,
    val name: String,
    val ratio: Float
) {
    val hex: String
        get() = String.format(Locale.US, "#%06X", 0xFFFFFF and argb)
}

data class MediaColorPalette(
    val mediaUri: String,
    val swatches: List<DominantColorSwatch>,
    val colorNames: Set<String>
)

data class NamedColorFilter(
    val key: String,
    val label: String,
    val sampleArgb: Int
)

object MediaColorEvents {
    private val _dataVersion = MutableStateFlow(0L)
    val dataVersion: StateFlow<Long> = _dataVersion.asStateFlow()

    fun notifyChanged() {
        _dataVersion.update { it + 1L }
    }
}

/**
 * Extracts, caches, and searches major/dominant colors for photos and video thumbnails.
 */
class MediaColorPaletteStore private constructor(context: Context) :
    SQLiteOpenHelper(context.applicationContext, DB_NAME, null, DB_VERSION) {

    private val memoryCache = LruCache<String, MediaColorPalette>(512)

    override fun onConfigure(db: SQLiteDatabase) {
        super.onConfigure(db)
        db.enableWriteAheadLogging()
        runCatching { db.rawQuery("PRAGMA busy_timeout = 10000", null).use { it.moveToFirst() } }
    }

    override fun onCreate(db: SQLiteDatabase) {
        db.execSQL(
            """
            CREATE TABLE IF NOT EXISTS media_colors (
                media_uri TEXT PRIMARY KEY,
                swatches_serialized TEXT NOT NULL,
                color_names TEXT NOT NULL,
                updated_at INTEGER NOT NULL
            )
            """.trimIndent()
        )
    }

    override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) {
        onCreate(db)
    }

    fun getCachedPalette(mediaUri: String): MediaColorPalette? {
        if (mediaUri.isBlank()) return null
        memoryCache.get(mediaUri)?.let { return it }
        val loaded = runCatching {
            readableDatabase.rawQuery(
                "SELECT swatches_serialized, color_names FROM media_colors WHERE media_uri = ? LIMIT 1",
                arrayOf(mediaUri)
            ).use { cursor ->
                if (cursor.moveToFirst()) {
                    deserializePalette(mediaUri, cursor.getString(0) ?: "", cursor.getString(1) ?: "")
                } else null
            }
        }.getOrNull()
        if (loaded != null) memoryCache.put(mediaUri, loaded)
        return loaded
    }

    fun getOrExtractPalette(context: Context, item: MediaItem): MediaColorPalette? {
        getCachedPalette(item.uri)?.let { return it }
        val bitmap = decodeSmallBitmap(context, item) ?: return null
        val palette = try {
            extractPaletteFromBitmap(item.uri, bitmap)
        } finally {
            bitmap.recycle()
        }
        if (palette.swatches.isNotEmpty()) {
            savePalette(palette)
        }
        return palette
    }

    fun savePalette(palette: MediaColorPalette) {
        val serialized = palette.swatches.joinToString("|") {
            "${it.argb},${it.name},${String.format(Locale.US, "%.3f", it.ratio)}"
        }
        val namesCsv = palette.colorNames.joinToString(",") { it.lowercase(Locale.US) }
        runCatching {
            val values = ContentValues().apply {
                put("media_uri", palette.mediaUri)
                put("swatches_serialized", serialized)
                put("color_names", namesCsv)
                put("updated_at", System.currentTimeMillis())
            }
            writableDatabase.insertWithOnConflict("media_colors", null, values, SQLiteDatabase.CONFLICT_REPLACE)
        }
        memoryCache.put(palette.mediaUri, palette)
        MediaColorEvents.notifyChanged()
    }

    fun getAllCachedPalettes(): Map<String, MediaColorPalette> = runCatching {
        val out = HashMap<String, MediaColorPalette>()
        readableDatabase.rawQuery(
            "SELECT media_uri, swatches_serialized, color_names FROM media_colors",
            null
        ).use { cursor ->
            while (cursor.moveToNext()) {
                val uri = cursor.getString(0) ?: continue
                val pal = deserializePalette(uri, cursor.getString(1) ?: "", cursor.getString(2) ?: "")
                out[uri] = pal
                memoryCache.put(uri, pal)
            }
        }
        out
    }.getOrDefault(emptyMap())

    fun getUrisForColor(colorKey: String): Set<String> {
        val normalized = normalizeColorKey(colorKey) ?: return emptySet()
        return runCatching {
            val uris = LinkedHashSet<String>()
            readableDatabase.rawQuery(
                "SELECT media_uri FROM media_colors WHERE (',' || color_names || ',') LIKE ?",
                arrayOf("%,$normalized,%")
            ).use { cursor ->
                while (cursor.moveToNext()) {
                    cursor.getString(0)?.let { uris.add(it) }
                }
            }
            uris
        }.getOrDefault(emptySet())
    }

    private fun deserializePalette(uri: String, rawSwatches: String, rawNames: String): MediaColorPalette {
        val swatches = rawSwatches.split("|").mapNotNull { entry ->
            val parts = entry.split(",")
            if (parts.size < 3) return@mapNotNull null
            val argb = parts[0].toIntOrNull() ?: return@mapNotNull null
            val name = parts[1]
            val ratio = parts[2].toFloatOrNull() ?: 0f
            DominantColorSwatch(argb = argb, name = name, ratio = ratio)
        }
        val names = rawNames.split(",").mapNotNull { it.trim().lowercase(Locale.US).takeIf(String::isNotEmpty) }.toSet()
        return MediaColorPalette(mediaUri = uri, swatches = swatches, colorNames = names)
    }

    companion object {
        private const val DB_NAME = "emre_media_colors.db"
        private const val DB_VERSION = 1

        val NAMED_COLORS: List<NamedColorFilter> = listOf(
            NamedColorFilter("red", "Red", 0xFFE53935.toInt()),
            NamedColorFilter("orange", "Orange", 0xFFFB8C00.toInt()),
            NamedColorFilter("yellow", "Yellow", 0xFFFDD835.toInt()),
            NamedColorFilter("green", "Green", 0xFF43A047.toInt()),
            NamedColorFilter("cyan", "Cyan", 0xFF00ACC1.toInt()),
            NamedColorFilter("blue", "Blue", 0xFF1E88E5.toInt()),
            NamedColorFilter("purple", "Purple", 0xFF8E24AA.toInt()),
            NamedColorFilter("pink", "Pink", 0xFFD81B60.toInt()),
            NamedColorFilter("brown", "Brown", 0xFF6D4C41.toInt()),
            NamedColorFilter("white", "White", 0xFFF5F5F5.toInt()),
            NamedColorFilter("gray", "Gray", 0xFF9E9E9E.toInt()),
            NamedColorFilter("black", "Black", 0xFF212121.toInt())
        )

        private val COLOR_SYNONYMS: Map<String, String> = mapOf(
            "red" to "red", "crimson" to "red", "scarlet" to "red", "maroon" to "red",
            "orange" to "orange", "amber" to "orange", "peach" to "orange", "coral" to "orange",
            "yellow" to "yellow", "gold" to "yellow", "golden" to "yellow", "cream" to "yellow",
            "green" to "green", "emerald" to "green", "lime" to "green", "olive" to "green", "mint" to "green",
            "cyan" to "cyan", "teal" to "cyan", "turquoise" to "cyan", "aqua" to "cyan",
            "blue" to "blue", "navy" to "blue", "indigo" to "blue", "sky" to "blue", "azure" to "blue",
            "purple" to "purple", "violet" to "purple", "lavender" to "purple", "magenta" to "purple",
            "pink" to "pink", "rose" to "pink", "fuchsia" to "pink",
            "brown" to "brown", "tan" to "brown", "beige" to "brown", "khaki" to "brown",
            "white" to "white", "ivory" to "white", "snow" to "white",
            "gray" to "gray", "grey" to "gray", "silver" to "gray", "slate" to "gray",
            "black" to "black", "dark" to "black", "charcoal" to "black"
        )

        fun normalizeColorKey(raw: String): String? =
            COLOR_SYNONYMS[raw.trim().lowercase(Locale.US)]

        @Volatile
        private var instance: MediaColorPaletteStore? = null

        fun getInstance(context: Context): MediaColorPaletteStore {
            return instance ?: synchronized(this) {
                instance ?: MediaColorPaletteStore(context.applicationContext).also { instance = it }
            }
        }

        private fun decodeSmallBitmap(context: Context, item: MediaItem): Bitmap? {
            val uri = Uri.parse(item.uri)
            return runCatching {
                if (item.isVideo) {
                    val retriever = android.media.MediaMetadataRetriever()
                    try {
                        retriever.setDataSource(context, uri)
                        val frame = retriever.getFrameAtTime(0L)
                        if (frame != null) {
                            val scaled = Bitmap.createScaledBitmap(frame, 64, 64, true)
                            if (scaled !== frame) frame.recycle()
                            scaled
                        } else null
                    } finally {
                        runCatching { retriever.release() }
                    }
                } else {
                    val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                    context.contentResolver.openInputStream(uri)?.use {
                        BitmapFactory.decodeStream(it, null, bounds)
                    }
                    val maxDim = maxOf(bounds.outWidth, bounds.outHeight).coerceAtLeast(1)
                    var sample = 1
                    while (maxDim / (sample * 2) >= 64) sample *= 2
                    val opts = BitmapFactory.Options().apply {
                        inSampleSize = sample
                        inPreferredConfig = Bitmap.Config.ARGB_8888
                    }
                    val decoded = context.contentResolver.openInputStream(uri)?.use {
                        BitmapFactory.decodeStream(it, null, opts)
                    } ?: return@runCatching null
                    if (decoded.width > 96 || decoded.height > 96) {
                        val scaled = Bitmap.createScaledBitmap(decoded, 64, 64, true)
                        if (scaled !== decoded) decoded.recycle()
                        scaled
                    } else decoded
                }
            }.getOrNull()
        }

        fun extractPaletteFromBitmap(mediaUri: String, bitmap: Bitmap, maxSwatches: Int = 5): MediaColorPalette {
            val width = bitmap.width
            val height = bitmap.height
            if (width <= 0 || height <= 0) {
                return MediaColorPalette(mediaUri, emptyList(), emptySet())
            }
            val pixels = IntArray(width * height)
            bitmap.getPixels(pixels, 0, width, 0, 0, width, height)

            // Quantize into 12-bit RGB buckets (4 bits per channel) for fast dominant color clustering
            class Bucket(var count: Int = 0, var rSum: Long = 0, var gSum: Long = 0, var bSum: Long = 0)
            val buckets = HashMap<Int, Bucket>(256)
            var totalValid = 0
            for (px in pixels) {
                if (Color.alpha(px) < 128) continue
                val r = Color.red(px)
                val g = Color.green(px)
                val b = Color.blue(px)
                val key = ((r shr 4) shl 8) or ((g shr 4) shl 4) or (b shr 4)
                val bucket = buckets.getOrPut(key) { Bucket() }
                bucket.count++
                bucket.rSum += r
                bucket.gSum += g
                bucket.bSum += b
                totalValid++
            }
            if (totalValid == 0) return MediaColorPalette(mediaUri, emptyList(), emptySet())

            val sortedBuckets = buckets.values.sortedByDescending { it.count }
            val chosen = ArrayList<DominantColorSwatch>(maxSwatches)
            val hsv = FloatArray(3)
            for (b in sortedBuckets) {
                if (chosen.size >= maxSwatches) break
                val r = (b.rSum / b.count).toInt().coerceIn(0, 255)
                val g = (b.gSum / b.count).toInt().coerceIn(0, 255)
                val bl = (b.bSum / b.count).toInt().coerceIn(0, 255)
                val argb = Color.rgb(r, g, bl)
                // Deduplicate visually near-identical swatches
                val tooClose = chosen.any { existing ->
                    abs(Color.red(existing.argb) - r) +
                        abs(Color.green(existing.argb) - g) +
                        abs(Color.blue(existing.argb) - bl) < 72
                }
                if (tooClose) continue
                Color.RGBToHSV(r, g, bl, hsv)
                val name = classifyHsvColor(hsv[0], hsv[1], hsv[2])
                chosen.add(
                    DominantColorSwatch(
                        argb = argb,
                        name = name,
                        ratio = (b.count.toFloat() / totalValid.toFloat()).coerceIn(0f, 1f)
                    )
                )
            }
            val names = chosen.mapTo(LinkedHashSet()) { it.name.lowercase(Locale.US) }
            return MediaColorPalette(mediaUri = mediaUri, swatches = chosen, colorNames = names)
        }

        fun classifyHsvColor(hue: Float, sat: Float, value: Float): String {
            if (value < 0.16f) return "black"
            if (sat < 0.14f) {
                return when {
                    value > 0.84f -> "white"
                    value < 0.28f -> "black"
                    else -> "gray"
                }
            }
            return when {
                hue < 15f || hue >= 342f -> "red"
                hue < 42f -> if (value < 0.55f && sat < 0.75f) "brown" else "orange"
                hue < 68f -> if (value < 0.50f) "brown" else "yellow"
                hue < 165f -> "green"
                hue < 198f -> "cyan"
                hue < 258f -> "blue"
                hue < 305f -> "purple"
                else -> "pink"
            }
        }
    }
}

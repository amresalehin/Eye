package com.amresalehin.emregallery.core.catalog

import android.content.ContentValues
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color
import android.net.Uri
import android.os.Build
import android.util.LruCache
import android.util.Size
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import java.util.Locale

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
 * Extracts, caches, and ranks major/dominant colors for photos and video thumbnails.
 *
 * Uses direct perceptual HSV pixel classification (with subtle center-subject weighting)
 * so shaded vivid colors stay grouped together instead of fragmenting into RGB cubes,
 * requires minimum area dominance so 1% accents don't pollute searches, and ranks results
 * by actual color coverage ratio.
 */
class MediaColorPaletteStore private constructor(context: Context) :
    SQLiteOpenHelper(context.applicationContext, DB_NAME, null, DB_VERSION) {

    private val memoryCache = LruCache<String, MediaColorPalette>(1024)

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
        if (oldVersion < 2) {
            // Clear legacy v1 12-bit RGB rows that lacked dominance thresholds so photos
            // re-index cleanly with accurate perceptual coverage ratios.
            runCatching { db.execSQL("DELETE FROM media_colors") }
            memoryCache.evictAll()
        }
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

    fun getAllCachedUris(): Set<String> = runCatching {
        val out = HashSet<String>(1024)
        readableDatabase.rawQuery("SELECT media_uri FROM media_colors", null).use { cursor ->
            while (cursor.moveToNext()) {
                cursor.getString(0)?.let { out.add(it) }
            }
        }
        out
    }.getOrDefault(emptySet())

    fun getOrExtractPalette(context: Context, item: MediaItem): MediaColorPalette? {
        getCachedPalette(item.uri)?.let { return it }
        val bitmap = decodeSmallBitmap(context, item) ?: return null
        val palette = try {
            extractPaletteFromBitmap(item.uri, bitmap)
        } finally {
            if (!bitmap.isRecycled) bitmap.recycle()
        }
        if (palette.swatches.isNotEmpty()) {
            savePalette(palette)
        }
        return palette
    }

    fun savePalette(palette: MediaColorPalette) {
        savePalettesBatch(listOf(palette))
    }

    fun savePalettesBatch(palettes: List<MediaColorPalette>, notify: Boolean = true) {
        if (palettes.isEmpty()) return
        val now = System.currentTimeMillis()
        runCatching {
            val db = writableDatabase
            db.beginTransaction()
            try {
                for (palette in palettes) {
                    val serialized = palette.swatches.joinToString("|") {
                        "${it.argb},${it.name},${String.format(Locale.US, "%.3f", it.ratio)}"
                    }
                    val namesCsv = palette.colorNames.joinToString(",") { it.lowercase(Locale.US) }
                    val values = ContentValues().apply {
                        put("media_uri", palette.mediaUri)
                        put("swatches_serialized", serialized)
                        put("color_names", namesCsv)
                        put("updated_at", now)
                    }
                    db.insertWithOnConflict("media_colors", null, values, SQLiteDatabase.CONFLICT_REPLACE)
                    memoryCache.put(palette.mediaUri, palette)
                }
                db.setTransactionSuccessful()
            } finally {
                db.endTransaction()
            }
        }
        if (notify) {
            MediaColorEvents.notifyChanged()
        }
    }

    /**
     * Extracts palettes for up to [maxNewPerPass] uncached items using fast OS thumbnails
     * and batched SQLite writes so color search never stalls on large libraries.
     */
    suspend fun ensurePalettesExtracted(
        context: Context,
        items: List<MediaItem>,
        maxNewPerPass: Int = 400
    ): Int {
        if (items.isEmpty() || maxNewPerPass <= 0) return 0
        val cachedUris = getAllCachedUris()
        val batch = ArrayList<MediaColorPalette>(40)
        var extracted = 0
        try {
            for (item in items) {
                currentCoroutineContext().ensureActive()
                if (item.isTrashed || item.uri in cachedUris) continue
                val bitmap = decodeSmallBitmap(context, item) ?: continue
                val palette = try {
                    extractPaletteFromBitmap(item.uri, bitmap)
                } finally {
                    if (!bitmap.isRecycled) bitmap.recycle()
                }
                if (palette.swatches.isNotEmpty()) {
                    batch.add(palette)
                    extracted++
                    if (batch.size >= 40) {
                        savePalettesBatch(batch, notify = false)
                        batch.clear()
                    }
                    if (extracted >= maxNewPerPass) break
                }
            }
        } finally {
            if (batch.isNotEmpty()) {
                savePalettesBatch(batch, notify = false)
                batch.clear()
            }
            if (extracted > 0) {
                MediaColorEvents.notifyChanged()
            }
        }
        return extracted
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

    /**
     * Returns matching `mediaUri -> coverageRatio` sorted from strongest match to weakest.
     */
    fun getRankedUrisForColor(colorKey: String): LinkedHashMap<String, Float> {
        val normalized = normalizeColorKey(colorKey) ?: return LinkedHashMap()
        val matches = ArrayList<Pair<String, Float>>()
        runCatching {
            readableDatabase.rawQuery(
                "SELECT media_uri, swatches_serialized, color_names FROM media_colors WHERE (',' || color_names || ',') LIKE ?",
                arrayOf("%,$normalized,%")
            ).use { cursor ->
                while (cursor.moveToNext()) {
                    val uri = cursor.getString(0) ?: continue
                    val rawSwatches = cursor.getString(1) ?: ""
                    val rawNames = cursor.getString(2) ?: ""
                    val pal = deserializePalette(uri, rawSwatches, rawNames)
                    memoryCache.put(uri, pal)
                    var bestRatio = 0f
                    for (sw in pal.swatches) {
                        if (sw.name.equals(normalized, ignoreCase = true) && sw.ratio > bestRatio) {
                            bestRatio = sw.ratio
                        }
                    }
                    if (bestRatio > 0f) {
                        matches.add(uri to bestRatio)
                    }
                }
            }
        }
        matches.sortByDescending { it.second }
        val ranked = LinkedHashMap<String, Float>(matches.size * 2)
        for ((uri, ratio) in matches) {
            ranked[uri] = ratio
        }
        return ranked
    }

    fun getUrisForColor(colorKey: String): Set<String> =
        getRankedUrisForColor(colorKey).keys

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
        private const val DB_VERSION = 2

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

        private val COLOR_KEYS: Array<String> = Array(NAMED_COLORS.size) { NAMED_COLORS[it].key }
        private val COLOR_INDEX_BY_KEY: Map<String, Int> = COLOR_KEYS.withIndex().associate { it.value to it.index }
        private val ACHROMATIC_KEYS: Set<String> = setOf("white", "gray", "black")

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

        fun resetInstanceForRestore() {
            synchronized(this) {
                runCatching { instance?.close() }
                instance = null
            }
        }

        internal fun resetInstanceForTests() = resetInstanceForRestore()

        private fun decodeSmallBitmap(context: Context, item: MediaItem): Bitmap? {
            val uri = Uri.parse(item.uri)
            // Fast path on Android 10+: pre-cached OS thumbnail (~1-2ms for both photos & videos)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                val thumb = runCatching {
                    context.contentResolver.loadThumbnail(uri, Size(64, 64), null)
                }.getOrNull()
                if (thumb != null) {
                    return if (thumb.width > 80 || thumb.height > 80) {
                        val scaled = Bitmap.createScaledBitmap(thumb, 64, 64, true)
                        if (scaled !== thumb) thumb.recycle()
                        scaled
                    } else {
                        thumb
                    }
                }
            }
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
                    if (decoded.width > 80 || decoded.height > 80) {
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

            val colorCount = COLOR_KEYS.size
            val weightedMass = FloatArray(colorCount)
            val rawCounts = IntArray(colorCount)
            val rSum = LongArray(colorCount)
            val gSum = LongArray(colorCount)
            val bSum = LongArray(colorCount)
            val hsv = FloatArray(3)

            val centerMinX = (width * 0.2f).toInt()
            val centerMaxX = (width * 0.8f).toInt()
            val centerMinY = (height * 0.2f).toInt()
            val centerMaxY = (height * 0.8f).toInt()

            var totalWeight = 0f
            for (y in 0 until height) {
                val rowOff = y * width
                val inCenterY = y in centerMinY until centerMaxY
                for (x in 0 until width) {
                    val px = pixels[rowOff + x]
                    if (Color.alpha(px) < 128) continue
                    val r = Color.red(px)
                    val g = Color.green(px)
                    val b = Color.blue(px)
                    Color.RGBToHSV(r, g, b, hsv)
                    val colorName = classifyHsvColor(hsv[0], hsv[1], hsv[2])
                    val idx = COLOR_INDEX_BY_KEY[colorName] ?: continue
                    val w = if (inCenterY && x in centerMinX until centerMaxX) 1.25f else 1.0f
                    weightedMass[idx] += w
                    rawCounts[idx]++
                    rSum[idx] += r
                    gSum[idx] += g
                    bSum[idx] += b
                    totalWeight += w
                }
            }
            if (totalWeight <= 0f) return MediaColorPalette(mediaUri, emptyList(), emptySet())

            // Build sorted per-color summaries (grouped perceptually so shaded colors don't fragment)
            val candidates = ArrayList<DominantColorSwatch>(colorCount)
            for (i in 0 until colorCount) {
                val cnt = rawCounts[i]
                if (cnt <= 0) continue
                val ratio = (weightedMass[i] / totalWeight).coerceIn(0f, 1f)
                if (ratio < 0.03f) continue
                val r = (rSum[i] / cnt).toInt().coerceIn(0, 255)
                val g = (gSum[i] / cnt).toInt().coerceIn(0, 255)
                val bl = (bSum[i] / cnt).toInt().coerceIn(0, 255)
                candidates.add(
                    DominantColorSwatch(
                        argb = Color.rgb(r, g, bl),
                        name = COLOR_KEYS[i],
                        ratio = ratio
                    )
                )
            }
            candidates.sortByDescending { it.ratio }
            val chosen = candidates.take(maxSwatches.coerceAtLeast(1))

            // Apply dominance thresholds so minor 1-5% background specks don't pollute color searches
            val searchableNames = LinkedHashSet<String>()
            val topChromatic = chosen.firstOrNull { it.name !in ACHROMATIC_KEYS }
            val topOverall = chosen.firstOrNull()
            for (sw in chosen) {
                val isAchromatic = sw.name in ACHROMATIC_KEYS
                val passes = if (isAchromatic) {
                    sw.ratio >= 0.28f || (sw === topOverall && sw.ratio >= 0.22f)
                } else {
                    sw.ratio >= 0.12f || (sw === topChromatic && sw.ratio >= 0.08f)
                }
                if (passes) {
                    searchableNames.add(sw.name.lowercase(Locale.US))
                }
            }
            if (searchableNames.isEmpty() && topOverall != null) {
                searchableNames.add(topOverall.name.lowercase(Locale.US))
            }
            return MediaColorPalette(mediaUri = mediaUri, swatches = chosen, colorNames = searchableNames)
        }

        fun classifyHsvColor(hue: Float, sat: Float, value: Float): String {
            if (value < 0.15f) return "black"
            if (sat < 0.15f) {
                return when {
                    value > 0.82f -> "white"
                    value < 0.28f -> "black"
                    else -> "gray"
                }
            }
            return when {
                hue < 14f || hue >= 344f -> {
                    if (value < 0.42f && sat < 0.65f) "brown" else "red"
                }
                hue < 42f -> {
                    if (value < 0.58f && sat < 0.78f) "brown" else "orange"
                }
                hue < 68f -> {
                    if (value < 0.52f) "brown" else "yellow"
                }
                hue < 166f -> "green"
                hue < 198f -> "cyan"
                hue < 258f -> "blue"
                hue < 305f -> "purple"
                else -> "pink"
            }
        }
    }
}

package com.amresalehin.emre.widgets

import android.content.ContentUris
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Matrix
import android.net.Uri
import android.provider.MediaStore
import androidx.exifinterface.media.ExifInterface
import com.amresalehin.emre.core.media.hasMediaPermission
import com.amresalehin.emre.core.preferences.PreferencesRepository
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withTimeoutOrNull
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale
import kotlin.math.max
import kotlin.math.min
import kotlin.random.Random

data class WidgetPhotoCandidate(
    val uri: String,
    val dateMillis: Long
)

data class WidgetLibrarySnapshot(
    val photoCount: Int,
    val videoCount: Int,
    val favouriteCount: Int,
    val hasPermission: Boolean
)

sealed interface WidgetPhotoSelection {
    data object NoPermission : WidgetPhotoSelection
    data object Empty : WidgetPhotoSelection
    data class Selected(
        val uri: String,
        val caption: String,
        val index: Int
    ) : WidgetPhotoSelection
}

object WidgetMediaDataSource {

    private const val MAX_QUERY_CANDIDATES = 250
    private const val MAX_BITMAP_EDGE_PX = 720

    suspend fun loadLibrarySnapshot(context: Context): WidgetLibrarySnapshot {
        val permitted = hasMediaPermission(context)
        val favouritesCount = runCatching {
            withTimeoutOrNull(1_500L) {
                PreferencesRepository.getInstance(context).favourites.first().size
            } ?: 0
        }.getOrDefault(0)

        if (!permitted) {
            return WidgetLibrarySnapshot(
                photoCount = 0,
                videoCount = 0,
                favouriteCount = favouritesCount,
                hasPermission = false
            )
        }

        val photos = queryMediaStoreCount(context, MediaStore.Images.Media.EXTERNAL_CONTENT_URI)
        val videos = queryMediaStoreCount(context, MediaStore.Video.Media.EXTERNAL_CONTENT_URI)
        return WidgetLibrarySnapshot(
            photoCount = photos,
            videoCount = videos,
            favouriteCount = favouritesCount,
            hasPermission = true
        )
    }

    suspend fun selectPhotoForWidget(
        context: Context,
        config: PhotoWidgetConfig,
        advance: Boolean,
        nowMillis: Long = System.currentTimeMillis()
    ): WidgetPhotoSelection {
        if (!hasMediaPermission(context)) return WidgetPhotoSelection.NoPermission

        val favourites = if (config.source == PhotoWidgetSource.FAVOURITES) {
            runCatching {
                withTimeoutOrNull(1_500L) {
                    PreferencesRepository.getInstance(context).favourites.first()
                } ?: emptySet()
            }.getOrDefault(emptySet())
        } else {
            emptySet()
        }

        val recentCandidates = queryRecentImages(context, MAX_QUERY_CANDIDATES)
        if (recentCandidates.isEmpty()) return WidgetPhotoSelection.Empty

        val pool: List<WidgetPhotoCandidate>
        var resolvedSource = config.source

        when (config.source) {
            PhotoWidgetSource.FAVOURITES -> {
                val favMatches = recentCandidates.filter { it.uri in favourites }
                if (favMatches.isNotEmpty()) {
                    pool = favMatches
                } else {
                    val directFavs = favourites.mapNotNull { rawUri ->
                        querySingleImage(context, rawUri)
                    }
                    if (directFavs.isNotEmpty()) {
                        pool = directFavs
                    } else {
                        pool = recentCandidates
                        resolvedSource = PhotoWidgetSource.RECENT
                    }
                }
            }

            PhotoWidgetSource.ON_THIS_DAY -> {
                val onThisDay = recentCandidates.filter { isOnThisDay(it.dateMillis, nowMillis) }
                if (onThisDay.isNotEmpty()) {
                    pool = onThisDay
                } else {
                    pool = recentCandidates
                    resolvedSource = PhotoWidgetSource.RECENT
                }
            }

            PhotoWidgetSource.RECENT, PhotoWidgetSource.RANDOM -> {
                pool = recentCandidates
            }
        }

        val nextIndex = pickNextPhotoIndex(
            poolSize = pool.size,
            currentIndex = config.currentIndex,
            source = resolvedSource,
            advance = advance
        )
        val chosen = pool[nextIndex]
        val caption = formatPhotoCaption(
            dateMillis = chosen.dateMillis,
            source = resolvedSource,
            nowMillis = nowMillis
        )
        return WidgetPhotoSelection.Selected(
            uri = chosen.uri,
            caption = caption,
            index = nextIndex
        )
    }

    fun pickNextPhotoIndex(
        poolSize: Int,
        currentIndex: Int,
        source: PhotoWidgetSource,
        advance: Boolean,
        random: Random = Random.Default
    ): Int {
        if (poolSize <= 1) return 0
        val safeCurrent = currentIndex.coerceIn(0, poolSize - 1)
        if (source == PhotoWidgetSource.RANDOM) {
            if (!advance && currentIndex in 0 until poolSize) {
                return safeCurrent
            }
            var candidate = random.nextInt(poolSize)
            if (candidate == safeCurrent) {
                candidate = (candidate + 1) % poolSize
            }
            return candidate
        }
        return if (advance) (safeCurrent + 1) % poolSize else safeCurrent
    }

    fun isOnThisDay(candidateMillis: Long, nowMillis: Long): Boolean {
        if (candidateMillis <= 0L || nowMillis <= 0L) return false
        val nowCal = Calendar.getInstance().apply { timeInMillis = nowMillis }
        val candCal = Calendar.getInstance().apply { timeInMillis = candidateMillis }
        return candCal.get(Calendar.MONTH) == nowCal.get(Calendar.MONTH) &&
            candCal.get(Calendar.DAY_OF_MONTH) == nowCal.get(Calendar.DAY_OF_MONTH) &&
            candCal.get(Calendar.YEAR) < nowCal.get(Calendar.YEAR)
    }

    fun formatPhotoCaption(
        dateMillis: Long,
        source: PhotoWidgetSource,
        nowMillis: Long = System.currentTimeMillis()
    ): String {
        if (dateMillis <= 0L) return source.label
        val dateText = SimpleDateFormat("MMM d, yyyy", Locale.getDefault()).format(Date(dateMillis))
        return when (source) {
            PhotoWidgetSource.ON_THIS_DAY -> {
                val nowYear = Calendar.getInstance().apply { timeInMillis = nowMillis }.get(Calendar.YEAR)
                val photoYear = Calendar.getInstance().apply { timeInMillis = dateMillis }.get(Calendar.YEAR)
                val yearsAgo = (nowYear - photoYear).coerceAtLeast(1)
                if (yearsAgo == 1) "1 year ago" else "$yearsAgo years ago"
            }
            PhotoWidgetSource.FAVOURITES -> "Favourite · $dateText"
            else -> dateText
        }
    }

    fun formatCompactCount(count: Int): String {
        val safe = count.coerceAtLeast(0)
        return when {
            safe >= 1_000_000 -> String.format(Locale.US, "%.1fM", safe / 1_000_000f)
            safe >= 10_000 -> String.format(Locale.US, "%.1fK", safe / 1_000f)
            safe >= 1_000 -> String.format(Locale.US, "%.1fK", safe / 1_000f)
            else -> safe.toString()
        }
    }

    fun decodeWidgetBitmap(
        context: Context,
        uriString: String,
        targetWidthPx: Int = 540,
        targetHeightPx: Int = 540
    ): Bitmap? {
        val uri = runCatching { Uri.parse(uriString) }.getOrNull() ?: return null
        val reqW = targetWidthPx.coerceIn(180, MAX_BITMAP_EDGE_PX)
        val reqH = targetHeightPx.coerceIn(180, MAX_BITMAP_EDGE_PX)

        return runCatching {
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            context.contentResolver.openInputStream(uri)?.use { stream ->
                BitmapFactory.decodeStream(stream, null, bounds)
            }
            if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null

            val sampleSize = computeInSampleSize(bounds.outWidth, bounds.outHeight, reqW, reqH)
            val decodeOpts = BitmapFactory.Options().apply {
                inSampleSize = sampleSize
                inPreferredConfig = Bitmap.Config.RGB_565
            }
            val raw = context.contentResolver.openInputStream(uri)?.use { stream ->
                BitmapFactory.decodeStream(stream, null, decodeOpts)
            } ?: return null

            val rotation = readExifRotationDegrees(context, uri)
            val oriented = if (rotation != 0) {
                val matrix = Matrix().apply { postRotate(rotation.toFloat()) }
                val rotated = Bitmap.createBitmap(raw, 0, 0, raw.width, raw.height, matrix, true)
                if (rotated !== raw) raw.recycle()
                rotated
            } else {
                raw
            }

            centerCropAndScale(oriented, reqW, reqH)
        }.getOrNull()
    }

    internal fun computeInSampleSize(srcW: Int, srcH: Int, reqW: Int, reqH: Int): Int {
        var sample = 1
        if (srcH > reqH || srcW > reqW) {
            val halfH = srcH / 2
            val halfW = srcW / 2
            while ((halfH / sample) >= reqH && (halfW / sample) >= reqW) {
                sample *= 2
            }
        }
        return sample.coerceAtLeast(1)
    }

    private fun readExifRotationDegrees(context: Context, uri: Uri): Int {
        return runCatching {
            context.contentResolver.openInputStream(uri)?.use { stream ->
                when (
                    ExifInterface(stream).getAttributeInt(
                        ExifInterface.TAG_ORIENTATION,
                        ExifInterface.ORIENTATION_NORMAL
                    )
                ) {
                    ExifInterface.ORIENTATION_ROTATE_90 -> 90
                    ExifInterface.ORIENTATION_ROTATE_180 -> 180
                    ExifInterface.ORIENTATION_ROTATE_270 -> 270
                    else -> 0
                }
            } ?: 0
        }.getOrDefault(0)
    }

    private fun centerCropAndScale(src: Bitmap, targetW: Int, targetH: Int): Bitmap {
        val scale = max(targetW.toFloat() / src.width.toFloat(), targetH.toFloat() / src.height.toFloat())
        val scaledW = max(1, (src.width * scale).toInt())
        val scaledH = max(1, (src.height * scale).toInt())
        val scaled = if (scaledW != src.width || scaledH != src.height) {
            Bitmap.createScaledBitmap(src, scaledW, scaledH, true).also {
                if (it !== src) src.recycle()
            }
        } else {
            src
        }
        val cropW = min(targetW, scaled.width)
        val cropH = min(targetH, scaled.height)
        val x = ((scaled.width - cropW) / 2).coerceAtLeast(0)
        val y = ((scaled.height - cropH) / 2).coerceAtLeast(0)
        return Bitmap.createBitmap(scaled, x, y, cropW, cropH).also {
            if (it !== scaled) scaled.recycle()
        }
    }

    private fun queryMediaStoreCount(context: Context, contentUri: Uri): Int {
        return runCatching {
            context.contentResolver.query(
                contentUri,
                arrayOf(MediaStore.MediaColumns._ID),
                null,
                null,
                null
            )?.use { cursor -> cursor.count } ?: 0
        }.getOrDefault(0)
    }

    private fun queryRecentImages(context: Context, limit: Int): List<WidgetPhotoCandidate> {
        val projection = arrayOf(
            MediaStore.Images.Media._ID,
            MediaStore.Images.Media.DATE_TAKEN,
            MediaStore.Images.Media.DATE_ADDED
        )
        val results = ArrayList<WidgetPhotoCandidate>(min(limit, 64))
        runCatching {
            context.contentResolver.query(
                MediaStore.Images.Media.EXTERNAL_CONTENT_URI,
                projection,
                null,
                null,
                "${MediaStore.Images.Media.DATE_ADDED} DESC"
            )?.use { cursor ->
                val idIdx = cursor.getColumnIndex(MediaStore.Images.Media._ID)
                val takenIdx = cursor.getColumnIndex(MediaStore.Images.Media.DATE_TAKEN)
                val addedIdx = cursor.getColumnIndex(MediaStore.Images.Media.DATE_ADDED)
                while (cursor.moveToNext() && results.size < limit) {
                    if (idIdx < 0) continue
                    val id = cursor.getLong(idIdx)
                    val taken = if (takenIdx >= 0) cursor.getLong(takenIdx) else 0L
                    val added = if (addedIdx >= 0) cursor.getLong(addedIdx) * 1_000L else 0L
                    val uri = ContentUris.withAppendedId(
                        MediaStore.Images.Media.EXTERNAL_CONTENT_URI,
                        id
                    ).toString()
                    results += WidgetPhotoCandidate(
                        uri = uri,
                        dateMillis = if (taken > 0L) taken else added
                    )
                }
            }
        }
        return results
    }

    private fun querySingleImage(context: Context, rawUri: String): WidgetPhotoCandidate? {
        val uri = runCatching { Uri.parse(rawUri) }.getOrNull() ?: return null
        val projection = arrayOf(
            MediaStore.Images.Media.DATE_TAKEN,
            MediaStore.Images.Media.DATE_ADDED
        )
        return runCatching {
            context.contentResolver.query(uri, projection, null, null, null)?.use { cursor ->
                if (!cursor.moveToFirst()) return null
                val takenIdx = cursor.getColumnIndex(MediaStore.Images.Media.DATE_TAKEN)
                val addedIdx = cursor.getColumnIndex(MediaStore.Images.Media.DATE_ADDED)
                val taken = if (takenIdx >= 0) cursor.getLong(takenIdx) else 0L
                val added = if (addedIdx >= 0) cursor.getLong(addedIdx) * 1_000L else 0L
                WidgetPhotoCandidate(
                    uri = rawUri,
                    dateMillis = if (taken > 0L) taken else added
                )
            }
        }.getOrNull()
    }
}

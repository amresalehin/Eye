package com.amresalehin.emregallery.studio.batchorganizer

import android.content.Context
import android.content.Intent

/**
 * Shared constants, media extension sets, available UI tokens, and Tasker broadcast helper
 * for the Batch Organizer engine.
 */
object BatchOrganizerConstants {

    const val ACTION_FINISHED = "com.amresalehin.emregallery.batch.ACTION_FINISHED"
    const val EXTRA_ACTION_TYPE = "ACTION_TYPE"
    const val EXTRA_ACTION_PRESET = "ACTION_PRESET"
    const val EXTRA_PROCESSED_COUNT = "PROCESSED_COUNT"
    const val EXTRA_FAILED_COUNT = "FAILED_COUNT"
    const val EXTRA_STATUS = "STATUS"

    internal val IMAGE_EXTENSIONS = setOf(
        "jpg", "jpeg", "png", "webp", "heic", "heif", "avif", "bmp", "gif",
        "dng", "cr2", "cr3", "nef", "arw", "orf", "rw2", "raf", "tif", "tiff"
    )
    internal val VIDEO_EXTENSIONS = setOf(
        "mp4", "mkv", "mov", "avi", "webm", "3gp", "m4v", "mts", "m2ts", "ts", "wmv", "flv"
    )
    internal val EXIF_WRITABLE_EXTENSIONS = setOf("jpg", "jpeg", "webp", "png", "dng")

    val AVAILABLE_RENAME_TOKENS = listOf(
        "{DT:yyyyMMdd_HHmmss}" to "Full date & time",
        "{YYYY}" to "Year (4-digit)",
        "{MM}" to "Month (01–12)",
        "{DD}" to "Day (01–31)",
        "{HH}" to "Hour (00–23)",
        "{mm}" to "Minute",
        "{ss}" to "Second",
        "{MODEL}" to "Camera model",
        "{MAKE}" to "Camera make",
        "{CITY}" to "City (GPS)",
        "{COUNTRY}" to "Country (GPS)",
        "{NAME}" to "Original name",
        "{PARENT}" to "Parent folder",
        "{COUNTER}" to "Counter",
        "{RES}" to "Resolution",
        "{ISO}" to "ISO",
        "{RANDOM}" to "Random ID"
    )

    val AVAILABLE_FOLDER_TOKENS = listOf(
        "{YYYY}/{YYYY-MM}" to "Year / Year-Month",
        "{YYYY}/{YYYY-MM-DD}" to "Year / Date",
        "{YYYY}/{MONTH_NAME}" to "Year / Month Name",
        "{COUNTRY}/{CITY}" to "Country / City",
        "{COUNTRY}/{STATE}/{CITY}" to "Country / State / City",
        "{MAKE}/{MODEL}" to "Make / Camera Model",
        "{EXT}" to "File Extension"
    )

    internal fun sendFinishedBroadcast(
        context: Context,
        actionType: String,
        presetName: String,
        processed: Int,
        failed: Int
    ) {
        runCatching {
            val intent = Intent(ACTION_FINISHED).apply {
                putExtra(EXTRA_ACTION_TYPE, actionType)
                putExtra(EXTRA_ACTION_PRESET, presetName)
                putExtra(EXTRA_PROCESSED_COUNT, processed)
                putExtra(EXTRA_FAILED_COUNT, failed)
                putExtra(EXTRA_STATUS, if (failed == 0) "SUCCESS" else "COMPLETED_WITH_ERRORS")
            }
            context.sendBroadcast(intent)
        }
    }
}

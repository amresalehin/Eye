package com.amresalehin.emregallery.core.catalog

import androidx.compose.runtime.Immutable

@Immutable
data class MediaItem(
    val id: Long,
    val uri: String,
    val name: String,
    val mimeType: String?,
    val dateAddedSeconds: Long,
    val dateTakenMillis: Long,
    val sizeBytes: Long,
    val width: Int,
    val height: Int,
    val relativePath: String,
    val isVideo: Boolean,
    val durationMillis: Long = 0L,
    val isTrashed: Boolean = false,
    /** Clockwise video-track rotation from MediaStore (0, 90, 180, or 270 degrees). */
    val orientationDegrees: Int = 0,
    /** MediaStore file modification time, in seconds since epoch. */
    val dateModifiedSeconds: Long = 0L,
    /** Original MediaStore DATE_TAKEN value, kept separate from the resolved capture date. */
    val mediaStoreDateTakenMillis: Long? = null
)

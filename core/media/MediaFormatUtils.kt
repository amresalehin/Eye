package com.amresalehin.emregallery.core.media

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.location.Geocoder
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.os.Build
import androidx.core.content.ContextCompat
import androidx.exifinterface.media.ExifInterface
import com.amresalehin.emregallery.core.catalog.MediaItem
import java.io.ByteArrayOutputStream
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

fun hasMediaPermission(context: Context): Boolean {
    val checks = if (Build.VERSION.SDK_INT >= 33) {
        listOf(Manifest.permission.READ_MEDIA_IMAGES, Manifest.permission.READ_MEDIA_VIDEO)
    } else {
        listOf(Manifest.permission.READ_EXTERNAL_STORAGE)
    }
    return checks.any { ContextCompat.checkSelfPermission(context, it) == PackageManager.PERMISSION_GRANTED } ||
        (Build.VERSION.SDK_INT >= 34 && ContextCompat.checkSelfPermission(context, Manifest.permission.READ_MEDIA_VISUAL_USER_SELECTED) == PackageManager.PERMISSION_GRANTED)
}

fun hasNotificationPermission(context: Context): Boolean {
    return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
        ContextCompat.checkSelfPermission(
            context,
            Manifest.permission.POST_NOTIFICATIONS
        ) == PackageManager.PERMISSION_GRANTED
    } else {
        true
    }
}

fun areAppNotificationsEnabled(context: Context): Boolean =
    com.amresalehin.emregallery.AppNotifications.canPostNotifications(context)

fun isNotificationChannelEnabled(context: Context, channelId: String): Boolean =
    com.amresalehin.emregallery.AppNotifications.isChannelEnabled(context, channelId)

fun openNotificationSettings(context: Context, channelId: String? = null) {
    val intent = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
        if (!channelId.isNullOrBlank()) {
            android.content.Intent(android.provider.Settings.ACTION_CHANNEL_NOTIFICATION_SETTINGS).apply {
                putExtra(android.provider.Settings.EXTRA_APP_PACKAGE, context.packageName)
                putExtra(android.provider.Settings.EXTRA_CHANNEL_ID, channelId)
            }
        } else {
            android.content.Intent(android.provider.Settings.ACTION_APP_NOTIFICATION_SETTINGS).apply {
                putExtra(android.provider.Settings.EXTRA_APP_PACKAGE, context.packageName)
            }
        }
    } else {
        android.content.Intent(
            android.provider.Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
            Uri.parse("package:${context.packageName}")
        )
    }
    intent.addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK)
    runCatching { context.startActivity(intent) }.onFailure {
        val fallback = android.content.Intent(
            android.provider.Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
            Uri.parse("package:${context.packageName}")
        ).addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK)
        runCatching { context.startActivity(fallback) }
    }
}

fun openAppDetailsSettings(context: Context) {
    val intent = android.content.Intent(
        android.provider.Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
        Uri.parse("package:${context.packageName}")
    ).addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK)
    runCatching { context.startActivity(intent) }
}

fun hasAllFilesAccess(): Boolean {
    return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
        android.os.Environment.isExternalStorageManager()
    } else {
        true
    }
}

fun requestAllFilesAccess(context: Context) {
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
        val intent = try {
            android.content.Intent(
                android.provider.Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION,
                Uri.parse("package:${context.packageName}")
            )
        } catch (e: Exception) {
            if (e is kotlinx.coroutines.CancellationException) throw e
            runCatching { android.util.Log.w("MediaFormatUtils", "Suppressed exception: ${e.message}", e) }
            android.content.Intent(android.provider.Settings.ACTION_MANAGE_ALL_FILES_ACCESS_PERMISSION)
        }
        intent.addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK)
        runCatching { context.startActivity(intent) }
    }
}

fun hasMediaLocationPermission(context: Context): Boolean {
    return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
        ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_MEDIA_LOCATION) == PackageManager.PERMISSION_GRANTED
    } else {
        true
    }
}

fun reverseGeocodeLocation(context: Context, latitude: Double, longitude: Double): String? {
    if (!Geocoder.isPresent()) return null
    return runCatching {
        @Suppress("DEPRECATION")
        Geocoder(context, Locale.getDefault()).getFromLocation(latitude, longitude, 1)
            ?.firstOrNull()
            ?.let { address ->
                listOfNotNull(
                    address.subLocality,
                    address.locality,
                    address.subAdminArea,
                    address.adminArea,
                    address.countryName
                ).map { it.trim() }.filter { it.isNotBlank() }.distinct().joinToString(", ")
                    .takeIf { it.isNotBlank() }
            }
    }.getOrNull()
}

fun getPlaceDisplayName(context: Context, latitude: Double, longitude: Double): String? {
    com.amresalehin.emregallery.gallery.map.CustomPlaceStore.getInstance(context)
        .findMatchingPlace(latitude, longitude)
        ?.name
        ?.takeIf { it.isNotBlank() }
        ?.let { return it }
    if (!Geocoder.isPresent()) return null
    return runCatching {
        @Suppress("DEPRECATION")
        val addresses = Geocoder(context, Locale.getDefault()).getFromLocation(latitude, longitude, 1)
        val address = addresses?.firstOrNull() ?: return null

        val feature = address.featureName?.takeIf { name ->
            name.isNotBlank() && !name.all { it.isDigit() || it == '-' || it == '/' || it == ' ' }
        }
        val locality = address.locality ?: address.subLocality ?: address.subAdminArea
        val adminOrCountry = address.adminArea ?: address.countryName

        val parts = listOfNotNull(
            feature.takeIf { it != locality && it != adminOrCountry },
            locality,
            adminOrCountry.takeIf { it != locality }
        ).distinct()

        if (parts.isNotEmpty()) {
            parts.joinToString(", ")
        } else {
            listOfNotNull(
                address.subLocality,
                address.locality,
                address.subAdminArea,
                address.adminArea,
                address.countryName
            ).map { it.trim() }.filter { it.isNotBlank() }.distinct().joinToString(", ")
                .takeIf { it.isNotBlank() }
        }
    }.getOrNull()
}

fun readMediaMetadata(context: Context, item: MediaItem): Map<String, String> {
    val unified = com.amresalehin.emregallery.studio.metadata.UnifiedMetadataExtractor.extract(
        context = context,
        item = item,
        includeAllTags = false
    )
    val values = LinkedHashMap<String, String>()
    if (unified.make.isNotBlank()) values["make"] = unified.make
    if (unified.model.isNotBlank()) values["model"] = unified.model
    if (unified.lens.isNotBlank()) values["lens"] = unified.lens
    if (unified.software.isNotBlank()) values["software"] = unified.software
    unified.aperture?.let { values["aperture"] = it.toString() }
    unified.shutterSeconds?.let { values["shutter"] = it.toString() }
    unified.iso?.let { values["iso"] = it.toString() }
    unified.focalLengthMm?.let { values["focal"] = it.toString() }
    unified.flashFired?.let { values["flash"] = if (it) "1" else "0" }
    if (unified.colorSpace.isNotBlank()) values["color"] = unified.colorSpace
    if (unified.title.isNotBlank()) values["title"] = unified.title
    if (unified.description.isNotBlank()) values["description"] = unified.description
    if (unified.author.isNotBlank()) values["creator"] = unified.author
    if (unified.copyright.isNotBlank()) values["copyright"] = unified.copyright
    if (unified.keywords.isNotEmpty()) values["keywords"] = unified.keywords.joinToString(", ")
    unified.rating?.let { values["rating"] = it.toString() }
    if (unified.label.isNotBlank()) values["label"] = unified.label
    unified.captureDateMillis?.let {
        values["capture_date"] = com.amresalehin.emregallery.studio.metadata.UnifiedMetadataExtractor.formatIsoUtc(it)
        values["capture_date_source"] = unified.captureDateSource.displayName
    }

    val timelineEstimate = if (unified.latitude == null || unified.longitude == null) {
        com.amresalehin.emregallery.gallery.map.TimelineImportManager.ensureRestoredBlocking(context)
        com.amresalehin.emregallery.gallery.map.TimelineImportManager.state.value.report?.estimates
            ?.firstOrNull { it.id == item.uri }
    } else {
        null
    }
    val cachedFallback = if (unified.latitude == null || unified.longitude == null) {
        if (timelineEstimate == null) {
            runCatching {
                com.amresalehin.emregallery.gallery.map.PhotoMapLocationCache.getInstance(context.applicationContext)
                    .get(item.uri)
            }.getOrNull()
        } else {
            null
        }
    } else {
        null
    }

    val resolvedLat = unified.latitude ?: timelineEstimate?.latitude ?: cachedFallback?.point?.latitude
    val resolvedLon = unified.longitude ?: timelineEstimate?.longitude ?: cachedFallback?.point?.longitude
    val isEstimatedLocation = (unified.latitude == null || unified.longitude == null) && (
        timelineEstimate != null ||
            cachedFallback?.source == com.amresalehin.emregallery.gallery.map.PhotoMapLocationCache.SOURCE_ESTIMATED
        )
    val estimatedAccuracyMeters = timelineEstimate?.accuracyMeters ?: cachedFallback?.accuracyMeters

    if (resolvedLat != null && resolvedLon != null) {
        values["latitude"] = resolvedLat.toString()
        values["longitude"] = resolvedLon.toString()
        if (isEstimatedLocation) {
            values["location_estimated"] = "true"
            if (estimatedAccuracyMeters != null && estimatedAccuracyMeters.isFinite() && estimatedAccuracyMeters > 0.0) {
                values["location_accuracy_m"] = estimatedAccuracyMeters.toInt().coerceAtLeast(1).toString()
            }
        }
        val placeFromMeta = listOf(unified.city, unified.state, unified.country)
            .filter { it.isNotBlank() }.distinct().joinToString(", ")
        val customPlaceName = com.amresalehin.emregallery.gallery.map.CustomPlaceStore.getInstance(context)
            .findMatchingPlace(resolvedLat, resolvedLon)
            ?.name
            ?.takeIf { it.isNotBlank() }
        val geocoded = reverseGeocodeLocation(context, resolvedLat, resolvedLon)
            ?: placeFromMeta.takeIf { it.isNotBlank() }
        values["location"] = when {
            customPlaceName != null && !geocoded.isNullOrBlank() &&
                !geocoded.startsWith(customPlaceName, ignoreCase = true) -> "$customPlaceName · $geocoded"
            customPlaceName != null -> customPlaceName
            !geocoded.isNullOrBlank() -> geocoded
            else -> ""
        }
        if (values["location"].isNullOrBlank()) values.remove("location")
    } else {
        val placeFromMeta = listOf(unified.city, unified.state, unified.country)
            .filter { it.isNotBlank() }.distinct().joinToString(", ")
        if (placeFromMeta.isNotBlank()) values["location"] = placeFromMeta
    }

    unified.video?.let { v ->
        v.durationMs?.let { values["video_duration_ms"] = it.toString() }
        if (v.width > 0) values["video_width"] = v.width.toString()
        if (v.height > 0) values["video_height"] = v.height.toString()
        v.bitrateBps?.let { values["video_bitrate_bps"] = it.toString() }
        v.captureFrameRate?.let { values["video_capture_framerate"] = it.toString() }
        v.frameRate?.let { values["video_fps"] = String.format(Locale.US, "%.2f", it) }
        v.rotationDegrees?.let { values["video_rotation_degrees"] = it.toString() }
        v.trackCount?.let { values["video_track_count"] = it.toString() }
        if (v.videoCodec.isNotBlank()) values["video_codec"] = v.videoCodec
        if (v.audioCodec.isNotBlank()) values["audio_codec"] = v.audioCodec
        if (v.hdrFormat.isNotBlank()) values["hdr_format"] = v.hdrFormat
        if (v.containerFormat.isNotBlank()) values["mime_type"] = v.containerFormat
    }
    if (unified.c2pa.present) {
        values["c2pa_status"] = unified.c2pa.verificationStatus.label
        if (unified.c2pa.claimGenerator.isNotBlank()) values["c2pa_generator"] = unified.c2pa.claimGenerator
    }
    if (unified.hasSidecarXmp) values["sidecar_xmp"] = unified.sidecarXmpPath.ifBlank { "Present" }
    if (unified.hasConflict) values["conflicts_count"] = unified.conflicts.size.toString()
    return values
}



fun formatMediaSubtitle(item: MediaItem): String {
    val millis = item.dateTakenMillis.takeIf { it > 0 } ?: (item.dateAddedSeconds * 1000L)
    val datePart = if (millis > 0) {
        val date = Date(millis)
        val dateFormat = SimpleDateFormat("d MMM yyyy", Locale.ENGLISH)
        val timeFormat = SimpleDateFormat("h:mm a", Locale.ENGLISH)
        "${dateFormat.format(date)} · ${timeFormat.format(date)}"
    } else null
    val sizePart = if (item.sizeBytes > 0) formatBytes(item.sizeBytes) else null
    return listOfNotNull(datePart, sizePart).joinToString(" · ")
}


fun formatBytes(bytes: Long): String = when {
    bytes <= 0 -> "Not available"
    bytes < 1024 -> "$bytes B"
    bytes < 1024 * 1024 -> "%.1f KB".format(bytes / 1024.0)
    bytes < 1024L * 1024 * 1024 -> "%.1f MB".format(bytes / (1024.0 * 1024))
    else -> "%.2f GB".format(bytes / (1024.0 * 1024 * 1024))
}

fun formatDuration(ms: Long): String {
    val totalSeconds = ms.coerceAtLeast(0L) / 1000L
    val hours = totalSeconds / 3600L
    val minutes = (totalSeconds % 3600L) / 60L
    val seconds = totalSeconds % 60L
    return if (hours > 0L) {
        "%d:%02d:%02d".format(hours, minutes, seconds)
    } else {
        "%d:%02d".format(minutes, seconds)
    }
}

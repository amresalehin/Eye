package com.amresalehin.emre.core.media

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.location.Address
import android.location.Geocoder
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.os.Build
import androidx.core.content.ContextCompat
import androidx.exifinterface.media.ExifInterface
import com.amresalehin.emre.core.catalog.MediaItem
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
    com.amresalehin.emre.AppNotifications.canPostNotifications(context)

fun isNotificationChannelEnabled(context: Context, channelId: String): Boolean =
    com.amresalehin.emre.AppNotifications.isChannelEnabled(context, channelId)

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

private val PLUS_CODE_REGEX = Regex("^[A-Z0-9]{2,8}\\+[A-Z0-9]{2,4}$", RegexOption.IGNORE_CASE)

private fun isUsableAddressToken(token: String?): Boolean {
    val clean = token?.trim().orEmpty()
    if (clean.isBlank()) return false
    if (clean.equals("Unnamed Road", ignoreCase = true)) return false
    if (PLUS_CODE_REGEX.matches(clean)) return false
    return true
}

private fun isUsablePlaceLabel(token: String?): Boolean {
    if (!isUsableAddressToken(token)) return false
    val clean = token!!.trim()
    if (clean.all { it.isDigit() || it == '-' || it == '/' || it == '#' || it == ' ' }) return false
    return true
}

private fun deduplicateParts(parts: List<String?>): List<String> {
    val seen = LinkedHashSet<String>()
    val result = mutableListOf<String>()
    for (raw in parts) {
        val clean = raw?.trim().orEmpty()
        if (clean.isBlank()) continue
        val key = clean.lowercase(Locale.ROOT)
        if (seen.add(key)) {
            result += clean
        }
    }
    return result
}

private fun addressSpecificityScore(address: Address): Int {
    var score = 0
    if (isUsablePlaceLabel(address.premises)) score += 5
    if (isUsablePlaceLabel(address.featureName) &&
        !address.featureName.equals(address.locality, ignoreCase = true) &&
        !address.featureName.equals(address.adminArea, ignoreCase = true) &&
        !address.featureName.equals(address.countryName, ignoreCase = true)
    ) score += 4
    if (isUsableAddressToken(address.thoroughfare)) score += 4
    if (isUsableAddressToken(address.subLocality)) score += 3
    if (isUsableAddressToken(address.locality)) score += 2
    val line0 = runCatching { address.getAddressLine(0) }.getOrNull()
    if (!line0.isNullOrBlank()) {
        val usableLineParts = line0.split(",").map { it.trim() }.count { isUsableAddressToken(it) }
        score += usableLineParts.coerceAtMost(5)
    }
    return score
}

internal fun formatDetailedAddress(address: Address): String? {
    val premises = address.premises?.trim()?.takeIf { isUsablePlaceLabel(it) }
    val thoroughfare = address.thoroughfare?.trim()?.takeIf { isUsableAddressToken(it) }
    val subThoroughfare = address.subThoroughfare?.trim()?.takeIf { isUsableAddressToken(it) }
    val streetLine = when {
        subThoroughfare != null && thoroughfare != null &&
            !thoroughfare.startsWith(subThoroughfare, ignoreCase = true) -> "$subThoroughfare $thoroughfare"
        thoroughfare != null -> thoroughfare
        else -> null
    }
    val subLocality = address.subLocality?.trim()?.takeIf { isUsableAddressToken(it) }
    val locality = address.locality?.trim()?.takeIf { isUsableAddressToken(it) }
    val subAdminArea = address.subAdminArea?.trim()?.takeIf { isUsableAddressToken(it) }
    val adminArea = address.adminArea?.trim()?.takeIf { isUsableAddressToken(it) }
    val postalCode = address.postalCode?.trim()?.takeIf { it.isNotBlank() }
    val countryName = address.countryName?.trim()?.takeIf { isUsableAddressToken(it) }

    val feature = address.featureName?.trim()?.takeIf { name ->
        isUsablePlaceLabel(name) &&
            !name.equals(premises, ignoreCase = true) &&
            !name.equals(thoroughfare, ignoreCase = true) &&
            !name.equals(subThoroughfare, ignoreCase = true) &&
            !name.equals(streetLine, ignoreCase = true) &&
            !name.equals(subLocality, ignoreCase = true) &&
            !name.equals(locality, ignoreCase = true) &&
            !name.equals(subAdminArea, ignoreCase = true) &&
            !name.equals(adminArea, ignoreCase = true) &&
            !name.equals(postalCode, ignoreCase = true) &&
            !name.equals(countryName, ignoreCase = true)
    }

    val hasFineDetail = premises != null || feature != null || streetLine != null || subLocality != null
    if (!hasFineDetail) {
        val line0 = runCatching { address.getAddressLine(0) }.getOrNull().orEmpty()
        val lineParts = deduplicateParts(
            line0.split(",").mapNotNull { segment ->
                val trimmed = segment.trim()
                val withoutLeadingPlusCode = trimmed.split(Regex("\\s+"), limit = 2).let { tokens ->
                    if (tokens.size == 2 && PLUS_CODE_REGEX.matches(tokens[0])) tokens[1].trim() else trimmed
                }
                withoutLeadingPlusCode.takeIf { isUsableAddressToken(it) }
            }
        )
        if (lineParts.size >= 3) {
            return lineParts.joinToString(", ")
        }
    }

    val structured = deduplicateParts(
        listOf(
            premises,
            feature,
            streetLine,
            subLocality,
            locality,
            subAdminArea,
            adminArea,
            countryName
        )
    )
    return structured.joinToString(", ").takeIf { it.isNotBlank() }
}

fun reverseGeocodeLocation(context: Context, latitude: Double, longitude: Double): String? {
    if (!Geocoder.isPresent()) return null
    return runCatching {
        @Suppress("DEPRECATION")
        val addresses = Geocoder(context, Locale.getDefault()).getFromLocation(latitude, longitude, 3)
            .orEmpty()
        val best = addresses.maxByOrNull { addressSpecificityScore(it) } ?: return@runCatching null
        formatDetailedAddress(best)
    }.getOrNull()
}

fun getPlaceDisplayName(context: Context, latitude: Double, longitude: Double): String? {
    com.amresalehin.emre.gallery.map.CustomPlaceStore.getInstance(context)
        .findMatchingPlace(latitude, longitude)
        ?.name
        ?.takeIf { it.isNotBlank() }
        ?.let { return it }
    if (!Geocoder.isPresent()) return null
    return runCatching {
        @Suppress("DEPRECATION")
        val addresses = Geocoder(context, Locale.getDefault()).getFromLocation(latitude, longitude, 3).orEmpty()
        val address = addresses.maxByOrNull { addressSpecificityScore(it) } ?: return null

        val feature = (address.premises ?: address.featureName)?.trim()?.takeIf { isUsablePlaceLabel(it) }
        val streetOrArea = address.thoroughfare?.trim()?.takeIf { isUsableAddressToken(it) }
            ?: address.subLocality?.trim()?.takeIf { isUsableAddressToken(it) }
        val locality = address.locality ?: address.subLocality ?: address.subAdminArea
        val adminOrCountry = address.adminArea ?: address.countryName

        val parts = deduplicateParts(
            listOf(
                feature?.takeIf { !it.equals(locality, ignoreCase = true) && !it.equals(adminOrCountry, ignoreCase = true) },
                streetOrArea?.takeIf { !it.equals(locality, ignoreCase = true) },
                locality,
                adminOrCountry?.takeIf { !it.equals(locality, ignoreCase = true) }
            )
        )

        if (parts.isNotEmpty()) {
            parts.joinToString(", ")
        } else {
            formatDetailedAddress(address)
        }
    }.getOrNull()
}

fun readMediaMetadata(context: Context, item: MediaItem): Map<String, String> {
    val unified = com.amresalehin.emre.metadata.UnifiedMetadataExtractor.extract(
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
        values["capture_date"] = com.amresalehin.emre.metadata.UnifiedMetadataExtractor.formatIsoUtc(it)
        values["capture_date_source"] = unified.captureDateSource.displayName
    }

    val timelineEstimate = if (unified.latitude == null || unified.longitude == null) {
        com.amresalehin.emre.gallery.map.TimelineImportManager.ensureRestoredBlocking(context)
        com.amresalehin.emre.gallery.map.TimelineImportManager.state.value.report?.estimates
            ?.firstOrNull { it.id == item.uri }
    } else {
        null
    }
    val cachedFallback = if (unified.latitude == null || unified.longitude == null) {
        if (timelineEstimate == null) {
            runCatching {
                com.amresalehin.emre.gallery.map.PhotoMapLocationCache.getInstance(context.applicationContext)
                    .get(item.uri)
            }.getOrNull()
        } else {
            null
        }
    } else {
        null
    }

    val aiInMemoryEstimate = if (unified.latitude == null || unified.longitude == null) {
        if (timelineEstimate == null && cachedFallback?.point == null) {
            com.amresalehin.emre.gallery.map.AiLocationEstimationManager.singleStates.value[item.uri]?.estimate
                ?: com.amresalehin.emre.gallery.map.AiLocationEstimationManager.batchState.value.estimates
                    .firstOrNull { it.mediaUri == item.uri }
        } else {
            null
        }
    } else {
        null
    }

    val resolvedLat = unified.latitude ?: timelineEstimate?.latitude ?: cachedFallback?.point?.latitude ?: aiInMemoryEstimate?.latitude
    val resolvedLon = unified.longitude ?: timelineEstimate?.longitude ?: cachedFallback?.point?.longitude ?: aiInMemoryEstimate?.longitude
    val isEstimatedLocation = (unified.latitude == null || unified.longitude == null) && (
        timelineEstimate != null ||
            cachedFallback?.isEstimated == true ||
            aiInMemoryEstimate != null
        )
    val estimatedAccuracyMeters = timelineEstimate?.accuracyMeters
        ?: cachedFallback?.accuracyMeters
        ?: aiInMemoryEstimate?.cep50Meters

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
        val customPlaceName = com.amresalehin.emre.gallery.map.CustomPlaceStore.getInstance(context)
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

package com.amresalehin.emregallery.studio.metadata

import androidx.exifinterface.media.ExifInterface
import java.io.File
import java.util.Date
import java.util.Locale

/**
 * Built-in ExifTool quick recipes, writable EXIF/XMP tag catalog, and tag-alias resolver.
 */
internal object ExifToolTagCatalog {

    val QUICK_RECIPES: List<ExifToolEngine.ExifToolRecipe> = listOf(
        ExifToolEngine.ExifToolRecipe("Strip GPS", "-gps:all="),
        ExifToolEngine.ExifToolRecipe("Privacy Clean", "-all= -TagsFromFile @ -Orientation -Copyright"),
        ExifToolEngine.ExifToolRecipe("Date ← Filename", "-DateTimeOriginal<Filename"),
        ExifToolEngine.ExifToolRecipe("File Time ← EXIF", "-FileModifyDate<DateTimeOriginal"),
        ExifToolEngine.ExifToolRecipe("EXIF ← File Time", "-DateTimeOriginal<FileModifyDate"),
        ExifToolEngine.ExifToolRecipe("Shift +5h30m", "-AllDates+=\"0:0:0 5:30:0\""),
        ExifToolEngine.ExifToolRecipe("Strip Camera IDs", "-Camera:all="),
        ExifToolEngine.ExifToolRecipe("5★ + Green", "-XMP:Rating=5 -XMP:Label=Green")
    )

    val WRITABLE_TAG_CATALOG: List<ExifToolEngine.ExifTagSpec> = listOf(
        // Editorial
        ExifToolEngine.ExifTagSpec("DocumentName", "Title / DocumentName", ExifToolEngine.TagCategory.EDITORIAL, "Sunset at Howrah Bridge"),
        ExifToolEngine.ExifTagSpec(ExifInterface.TAG_IMAGE_DESCRIPTION, "Description / Caption", ExifToolEngine.TagCategory.EDITORIAL, "Golden hour view"),
        ExifToolEngine.ExifTagSpec(ExifInterface.TAG_ARTIST, "Artist / Author", ExifToolEngine.TagCategory.EDITORIAL, "Amre Salehin"),
        ExifToolEngine.ExifTagSpec(ExifInterface.TAG_COPYRIGHT, "Copyright", ExifToolEngine.TagCategory.EDITORIAL, "© 2026 Amre Salehin"),
        ExifToolEngine.ExifTagSpec(ExifInterface.TAG_USER_COMMENT, "UserComment", ExifToolEngine.TagCategory.EDITORIAL, "Shot on tripod"),
        ExifToolEngine.ExifTagSpec(ExifInterface.TAG_CAMERA_OWNER_NAME, "CameraOwnerName", ExifToolEngine.TagCategory.EDITORIAL, "Amre Salehin"),
        // Camera
        ExifToolEngine.ExifTagSpec(ExifInterface.TAG_MAKE, "Make", ExifToolEngine.TagCategory.CAMERA, "Fujifilm"),
        ExifToolEngine.ExifTagSpec(ExifInterface.TAG_MODEL, "Model", ExifToolEngine.TagCategory.CAMERA, "X-T5"),
        ExifToolEngine.ExifTagSpec(ExifInterface.TAG_LENS_MAKE, "LensMake", ExifToolEngine.TagCategory.CAMERA, "FUJIFILM"),
        ExifToolEngine.ExifTagSpec(ExifInterface.TAG_LENS_MODEL, "LensModel", ExifToolEngine.TagCategory.CAMERA, "XF 35mm f/1.4 R"),
        ExifToolEngine.ExifTagSpec(ExifInterface.TAG_SOFTWARE, "Software", ExifToolEngine.TagCategory.CAMERA, "Emre"),
        ExifToolEngine.ExifTagSpec(ExifInterface.TAG_BODY_SERIAL_NUMBER, "BodySerialNumber", ExifToolEngine.TagCategory.CAMERA, "SN123456"),
        ExifToolEngine.ExifTagSpec(ExifInterface.TAG_LENS_SERIAL_NUMBER, "LensSerialNumber", ExifToolEngine.TagCategory.CAMERA, "LSN987654"),
        // Exposure
        ExifToolEngine.ExifTagSpec(ExifInterface.TAG_PHOTOGRAPHIC_SENSITIVITY, "ISO", ExifToolEngine.TagCategory.EXPOSURE, "400"),
        ExifToolEngine.ExifTagSpec(ExifInterface.TAG_F_NUMBER, "FNumber (Aperture)", ExifToolEngine.TagCategory.EXPOSURE, "1.8"),
        ExifToolEngine.ExifTagSpec(ExifInterface.TAG_EXPOSURE_TIME, "ExposureTime (sec)", ExifToolEngine.TagCategory.EXPOSURE, "0.008"),
        ExifToolEngine.ExifTagSpec(ExifInterface.TAG_FOCAL_LENGTH, "FocalLength (mm)", ExifToolEngine.TagCategory.EXPOSURE, "3500/100"),
        ExifToolEngine.ExifTagSpec(ExifInterface.TAG_FOCAL_LENGTH_IN_35MM_FILM, "FocalLengthIn35mmFilm", ExifToolEngine.TagCategory.EXPOSURE, "50"),
        ExifToolEngine.ExifTagSpec(ExifInterface.TAG_EXPOSURE_BIAS_VALUE, "ExposureBiasValue (EV)", ExifToolEngine.TagCategory.EXPOSURE, "-0.33"),
        ExifToolEngine.ExifTagSpec(ExifInterface.TAG_WHITE_BALANCE, "WhiteBalance (0=Auto,1=Manual)", ExifToolEngine.TagCategory.EXPOSURE, "0"),
        ExifToolEngine.ExifTagSpec(ExifInterface.TAG_FLASH, "Flash", ExifToolEngine.TagCategory.EXPOSURE, "0"),
        ExifToolEngine.ExifTagSpec(ExifInterface.TAG_METERING_MODE, "MeteringMode", ExifToolEngine.TagCategory.EXPOSURE, "5"),
        ExifToolEngine.ExifTagSpec(ExifInterface.TAG_EXPOSURE_PROGRAM, "ExposureProgram", ExifToolEngine.TagCategory.EXPOSURE, "3"),
        // Dates
        ExifToolEngine.ExifTagSpec(ExifInterface.TAG_DATETIME_ORIGINAL, "DateTimeOriginal", ExifToolEngine.TagCategory.DATES, "2026:12:16 18:30:00"),
        ExifToolEngine.ExifTagSpec(ExifInterface.TAG_DATETIME_DIGITIZED, "CreateDate / DateTimeDigitized", ExifToolEngine.TagCategory.DATES, "2026:12:16 18:30:00"),
        ExifToolEngine.ExifTagSpec(ExifInterface.TAG_DATETIME, "ModifyDate / DateTime", ExifToolEngine.TagCategory.DATES, "2026:12:16 18:30:00"),
        ExifToolEngine.ExifTagSpec("OffsetTimeOriginal", "OffsetTimeOriginal", ExifToolEngine.TagCategory.DATES, "+05:30"),
        ExifToolEngine.ExifTagSpec("OffsetTimeDigitized", "OffsetTimeDigitized", ExifToolEngine.TagCategory.DATES, "+05:30"),
        ExifToolEngine.ExifTagSpec("OffsetTime", "OffsetTime", ExifToolEngine.TagCategory.DATES, "+05:30"),
        // GPS
        ExifToolEngine.ExifTagSpec(ExifInterface.TAG_GPS_LATITUDE, "GPSLatitude", ExifToolEngine.TagCategory.GPS, "22.5726"),
        ExifToolEngine.ExifTagSpec(ExifInterface.TAG_GPS_LONGITUDE, "GPSLongitude", ExifToolEngine.TagCategory.GPS, "88.3639"),
        ExifToolEngine.ExifTagSpec(ExifInterface.TAG_GPS_ALTITUDE, "GPSAltitude (m)", ExifToolEngine.TagCategory.GPS, "12.5"),
        ExifToolEngine.ExifTagSpec(ExifInterface.TAG_GPS_IMG_DIRECTION, "GPSImgDirection", ExifToolEngine.TagCategory.GPS, "180/1"),
        // Technical
        ExifToolEngine.ExifTagSpec(ExifInterface.TAG_ORIENTATION, "Orientation (1..8)", ExifToolEngine.TagCategory.TECHNICAL, "1"),
        ExifToolEngine.ExifTagSpec(ExifInterface.TAG_COLOR_SPACE, "ColorSpace (1=sRGB)", ExifToolEngine.TagCategory.TECHNICAL, "1"),
        ExifToolEngine.ExifTagSpec(ExifInterface.TAG_IMAGE_UNIQUE_ID, "ImageUniqueID", ExifToolEngine.TagCategory.TECHNICAL, "a1b2c3d4"),
        // XMP
        ExifToolEngine.ExifTagSpec("xmp:Rating", "XMP Rating (0..5)", ExifToolEngine.TagCategory.XMP, "5", isXmp = true),
        ExifToolEngine.ExifTagSpec("xmp:Label", "XMP Label", ExifToolEngine.TagCategory.XMP, "Green", isXmp = true),
        ExifToolEngine.ExifTagSpec("dc:subject", "XMP Keywords / Subject", ExifToolEngine.TagCategory.XMP, "street, kolkata", isXmp = true),
        ExifToolEngine.ExifTagSpec("photoshop:City", "XMP City", ExifToolEngine.TagCategory.XMP, "Kolkata", isXmp = true),
        ExifToolEngine.ExifTagSpec("photoshop:State", "XMP State", ExifToolEngine.TagCategory.XMP, "West Bengal", isXmp = true),
        ExifToolEngine.ExifTagSpec("photoshop:Country", "XMP Country", ExifToolEngine.TagCategory.XMP, "India", isXmp = true),
        ExifToolEngine.ExifTagSpec("photoshop:Headline", "XMP Headline", ExifToolEngine.TagCategory.XMP, "Monsoon Evening", isXmp = true),
        ExifToolEngine.ExifTagSpec("photoshop:Credit", "XMP Credit", ExifToolEngine.TagCategory.XMP, "Personal Archive", isXmp = true),
        ExifToolEngine.ExifTagSpec("photoshop:Source", "XMP Source", ExifToolEngine.TagCategory.XMP, "Camera RAW", isXmp = true)
    )

    private val TAG_ALIASES: Map<String, String> = mapOf(
        "title" to "DocumentName",
        "documentname" to "DocumentName",
        "description" to ExifInterface.TAG_IMAGE_DESCRIPTION,
        "caption" to ExifInterface.TAG_IMAGE_DESCRIPTION,
        "imagedescription" to ExifInterface.TAG_IMAGE_DESCRIPTION,
        "artist" to ExifInterface.TAG_ARTIST,
        "author" to ExifInterface.TAG_ARTIST,
        "creator" to ExifInterface.TAG_ARTIST,
        "copyright" to ExifInterface.TAG_COPYRIGHT,
        "rights" to ExifInterface.TAG_COPYRIGHT,
        "make" to ExifInterface.TAG_MAKE,
        "model" to ExifInterface.TAG_MODEL,
        "lens" to ExifInterface.TAG_LENS_MODEL,
        "lensmodel" to ExifInterface.TAG_LENS_MODEL,
        "lensmake" to ExifInterface.TAG_LENS_MAKE,
        "software" to ExifInterface.TAG_SOFTWARE,
        "usercomment" to ExifInterface.TAG_USER_COMMENT,
        "comment" to ExifInterface.TAG_USER_COMMENT,
        "owner" to ExifInterface.TAG_CAMERA_OWNER_NAME,
        "cameraownername" to ExifInterface.TAG_CAMERA_OWNER_NAME,
        "iso" to ExifInterface.TAG_PHOTOGRAPHIC_SENSITIVITY,
        "isospeedratings" to ExifInterface.TAG_PHOTOGRAPHIC_SENSITIVITY,
        "photographicsensitivity" to ExifInterface.TAG_PHOTOGRAPHIC_SENSITIVITY,
        "aperture" to ExifInterface.TAG_F_NUMBER,
        "fnumber" to ExifInterface.TAG_F_NUMBER,
        "shutterspeed" to ExifInterface.TAG_EXPOSURE_TIME,
        "exposuretime" to ExifInterface.TAG_EXPOSURE_TIME,
        "focallength" to ExifInterface.TAG_FOCAL_LENGTH,
        "focallengthin35mmformat" to ExifInterface.TAG_FOCAL_LENGTH_IN_35MM_FILM,
        "focallengthin35mmfilm" to ExifInterface.TAG_FOCAL_LENGTH_IN_35MM_FILM,
        "exposurecompensation" to ExifInterface.TAG_EXPOSURE_BIAS_VALUE,
        "exposurebiasvalue" to ExifInterface.TAG_EXPOSURE_BIAS_VALUE,
        "orientation" to ExifInterface.TAG_ORIENTATION,
        "datetimeoriginal" to ExifInterface.TAG_DATETIME_ORIGINAL,
        "createdate" to ExifInterface.TAG_DATETIME_DIGITIZED,
        "datetimedigitized" to ExifInterface.TAG_DATETIME_DIGITIZED,
        "modifydate" to ExifInterface.TAG_DATETIME,
        "datetime" to ExifInterface.TAG_DATETIME,
        "offsettimeoriginal" to "OffsetTimeOriginal",
        "offsettimedigitized" to "OffsetTimeDigitized",
        "offsettime" to "OffsetTime"
    )

    fun resolveCanonicalExifKey(tag: String): String {
        val cleaned = tag.trim().substringAfter(':')
        return TAG_ALIASES[cleaned.lowercase(Locale.ROOT)] ?: cleaned
    }
}

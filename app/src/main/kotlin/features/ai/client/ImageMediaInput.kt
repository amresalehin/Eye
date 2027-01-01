package com.amresalehin.emre.ai.client

import android.content.ContentResolver
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color
import android.graphics.Matrix
import android.net.Uri
import android.os.Build
import android.os.Process
import android.provider.MediaStore
import android.util.Base64
import androidx.exifinterface.media.ExifInterface
import com.amresalehin.emre.core.preferences.AiConfig
import com.amresalehin.emre.core.ui.UiResponsivenessCoordinator
import com.amresalehin.emre.core.preferences.isLocalEndpoint
import com.amresalehin.emre.gallery.map.PhotoMapLocationCache
import com.amresalehin.emre.people.data.FaceClusterStore
import com.amresalehin.emre.people.data.FaceRecognitionSettings
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileInputStream
import java.io.InputStream
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.max
import kotlin.math.roundToInt
import com.amresalehin.emre.ai.chat.*
import com.amresalehin.emre.ai.settings.*

/**
 * Media metadata/EXIF prompt builders, EXIF-oriented JPEG encoding, vision probe generation,
 * and image/multimodal analysis orchestration.
 */
internal object AiVisionMediaSupport {

    suspend fun analyzeImage(
        httpClient: OkHttpClient,
        context: Context,
        mediaUri: String,
        config: AiConfig,
        relativePathHint: String? = null
    ): Result<AiMediaAnalysis> = withContext(Dispatchers.IO) {
        suspendRunCatching {
            require(config.enabled) { "AI features are currently paused." }
            if (com.amresalehin.emre.ai.ocr.aireader.LocalVlmVisionAnalyzer.isOnDeviceEndpoint(config.baseUrl)) {
                return@suspendRunCatching com.amresalehin.emre.ai.ocr.aireader.LocalVlmVisionAnalyzer.analyzeImage(
                    context = context,
                    mediaUri = mediaUri,
                    config = config
                )
            }
            val mediaMetadata = if (config.includeMetadataContext) {
                readMediaPromptMetadata(
                    context = context.applicationContext,
                    mediaUri = mediaUri,
                    includeLocation = config.includeLocationInPrompt,
                    includePeople = config.includePeopleInPrompt
                )
            } else {
                AiPromptMediaMetadata()
            }
            val prompt = buildAnalysisPrompt(
                template = config.analysisPromptTemplate,
                mediaMetadata = mediaMetadata,
                outputRequirements = config.analysisOutputRequirements,
                includeMetadataContext = config.includeMetadataContext,
                includeFileName = config.includeFileNameInPrompt,
                includeLocalPath = config.includeLocalPathInPrompt,
                includeDateTime = config.includeDateTimeInPrompt,
                includeLocation = config.includeLocationInPrompt,
                includePeople = config.includePeopleInPrompt,
                finalPromptOverride = config.analysisFinalPromptOverride
            )
            AiHttpSupport.validateCredentials(config)
            if (config.strictLocalOnly && !isLocalEndpoint(config.normalizedBaseUrl)) {
                error("Strict local-only mode is enabled.")
            }
            UiResponsivenessCoordinator.awaitUiIdle()
            val jpegBase64 = withContext(UiResponsivenessCoordinator.backgroundIndexingDispatcher) {
                runCatching { Process.setThreadPriority(Process.THREAD_PRIORITY_BACKGROUND) }
                encodeImageToJpegBase64(
                    context = context,
                    uriString = mediaUri,
                    maxDimension = config.analysisImageMaxDimension,
                    jpegQuality = config.analysisImageJpegQuality
                )
            }
                ?: error("Could not decode image for AI analysis.")
            val adapter = AiProtocolAdapters.selectAdapter(config.normalizedBaseUrl, config.protocolOverride)
            val rawResponse = AiProtocolAdapters.executePrompt(
                    httpClient = httpClient,
                adapter = adapter,
                prompt = prompt,
                jpegBase64 = jpegBase64,
                config = config,
                expectJson = true,
                systemPrompt = config.analysisSystemPrompt.trim().ifBlank { null }
            )

            AiAnalysisJsonParser.parseAnalysisJson(
                mediaUri = mediaUri,
                rawText = rawResponse,
                modelUsed = config.modelId
            )
        }
    }

    suspend fun askAboutImage(
        httpClient: OkHttpClient,
        context: Context,
        mediaUri: String,
        question: String,
        config: AiConfig
    ): Result<String> = withContext(Dispatchers.IO) {
        suspendRunCatching {
            require(config.enabled) { "AI features are currently paused." }
            val trimmedQuestion = question.trim()
            require(trimmedQuestion.isNotEmpty()) { "Enter a question first." }
            if (com.amresalehin.emre.ai.ocr.aireader.LocalVlmVisionAnalyzer.isOnDeviceEndpoint(config.baseUrl)) {
                return@suspendRunCatching com.amresalehin.emre.ai.ocr.aireader.LocalVlmVisionAnalyzer.askAboutImage(
                    context = context,
                    mediaUri = mediaUri,
                    question = trimmedQuestion,
                    config = config
                )
            }
            AiHttpSupport.validateCredentials(config)
            if (config.strictLocalOnly && !isLocalEndpoint(config.normalizedBaseUrl)) {
                error("Strict local-only mode is enabled.")
            }

            val prompt = buildString {
                append("Answer the user's question about this image accurately and concisely.\n")
                if (config.customPromptInstructions.isNotBlank()) {
                    append("\nUser preferences: ")
                    append(config.customPromptInstructions)
                    append("\n")
                }
                append("\nQuestion: ")
                append(trimmedQuestion)
            }

            val jpegBase64 = encodeImageToJpegBase64(
                context = context,
                uriString = mediaUri,
                maxDimension = config.analysisImageMaxDimension,
                jpegQuality = config.analysisImageJpegQuality
            )
                ?: error("Could not decode image.")
            val adapter = AiProtocolAdapters.selectAdapter(config.normalizedBaseUrl, config.protocolOverride)
            AiProtocolAdapters.executePrompt(
                    httpClient = httpClient,
                adapter = adapter,
                prompt = prompt,
                jpegBase64 = jpegBase64,
                config = config,
                expectJson = false
            ).trim()
        }
    }

    /**
     * Runs joint multimodal knowledge extraction (image + layout-preserved OCR + metadata)
     * returning raw structured JSON.
     */
    suspend fun extractMultimodalKnowledge(
        httpClient: OkHttpClient,
        context: Context,
        mediaUri: String,
        isVideo: Boolean,
        prompt: String,
        config: AiConfig
    ): Result<String> = withContext(Dispatchers.IO) {
        suspendRunCatching {
            require(config.enabled) { "AI features are currently paused." }
            if (com.amresalehin.emre.ai.ocr.aireader.LocalVlmVisionAnalyzer.isOnDeviceEndpoint(config.baseUrl)) {
                require(!isVideo) { "On-device VLM extraction supports image items only." }
                return@suspendRunCatching com.amresalehin.emre.ai.ocr.aireader.LocalVlmVisionAnalyzer.extractMultimodalKnowledge(
                    context = context,
                    mediaUri = mediaUri,
                    prompt = prompt,
                    config = config
                )
            }
            AiHttpSupport.validateCredentials(config)
            if (config.strictLocalOnly && !isLocalEndpoint(config.normalizedBaseUrl)) {
                error("Strict local-only mode is enabled.")
            }
            val jpegBase64 = if (isVideo) {
                null
            } else {
                encodeImageToJpegBase64(context, mediaUri)
                    ?: error("Could not decode image for multimodal knowledge extraction.")
            }
            val adapter = AiProtocolAdapters.selectAdapter(config.normalizedBaseUrl, config.protocolOverride)
            AiProtocolAdapters.executePrompt(
                    httpClient = httpClient,
                adapter = adapter,
                prompt = prompt,
                jpegBase64 = jpegBase64,
                config = config,
                expectJson = true
            )
        }
    }

    internal fun previewAnalysisPrompt(
        config: AiConfig,
        templateOverride: String = config.analysisPromptTemplate,
        outputRequirementsOverride: String = config.analysisOutputRequirements,
        finalPromptOverride: String = config.analysisFinalPromptOverride
    ): String = buildAnalysisPrompt(
        template = templateOverride,
        mediaMetadata = AiPromptMediaMetadata(
            fileName = "<image_file_name.jpg>",
            localPath = "<DCIM/Camera/image_file_name.jpg>",
            dateTime = "<2026-12-22 18:30:00 (EXIF capture time)>",
            location = "<latitude, longitude (if GPS EXIF exists)>",
            people = listOf("<Named Person (if recognized)>")
        ),
        outputRequirements = outputRequirementsOverride,
        includeMetadataContext = config.includeMetadataContext,
        includeFileName = config.includeFileNameInPrompt,
        includeLocalPath = config.includeLocalPathInPrompt,
        includeDateTime = config.includeDateTimeInPrompt,
        includeLocation = config.includeLocationInPrompt,
        includePeople = config.includePeopleInPrompt,
        finalPromptOverride = finalPromptOverride
    )

    internal fun buildAnalysisPrompt(
        template: String,
        mediaMetadata: AiPromptMediaMetadata = AiPromptMediaMetadata(),
        outputRequirements: String = AiConfig.MANDATORY_ANALYSIS_OUTPUT_REQUIREMENTS,
        includeMetadataContext: Boolean = true,
        includeFileName: Boolean = true,
        includeLocalPath: Boolean = true,
        includeDateTime: Boolean = true,
        includeLocation: Boolean = true,
        includePeople: Boolean = true,
        finalPromptOverride: String = ""
    ): String {
        val customFinal = finalPromptOverride.trim()
        if (customFinal.isNotEmpty()) {
            val namedPeople = mediaMetadata.people
                .map(String::trim)
                .filter { it.isNotBlank() && !it.equals("Unknown", ignoreCase = true) }
                .distinct()
            return customFinal
                .replace("<image_file_name.jpg>", mediaMetadata.fileName.ifBlank { "Not available" })
                .replace("<DCIM/Camera/image_file_name.jpg>", mediaMetadata.localPath.ifBlank { "Not available" })
                .replace("<2026-12-22 18:30:00 (EXIF capture time)>", mediaMetadata.dateTime.ifBlank { "Not available" })
                .replace(
                    "<latitude, longitude (if GPS EXIF exists)>",
                    mediaMetadata.location?.takeIf { it.isNotBlank() } ?: "Not available"
                )
                .replace(
                    "<Named Person (if recognized)>",
                    namedPeople.joinToString(", ").ifBlank { "Not available" }
                )
        }
        val editablePrompt = template.ifBlank { AiConfig.DEFAULT_ANALYSIS_PROMPT_TEMPLATE }
            .replace(
                Regex("""(?m)^[ \t]*"key_details"\s*:\s*[^\r\n]*,?[ \t]*\r?\n?"""),
                ""
            )
            .replace(Regex(""",([ \t]*\r?\n[ \t]*[}])""")) { it.groupValues[1] }
            .replace("{{existing_collections}}", "")
            .replace(Regex("(?im)^Existing collections:\\s*$"), "")
            .replace(
                "- Choose a clean collection name such as Receipts, Documents, Code, Chats, Notes, Travel, Food, Shopping, Design, Memes, Nature, People, or Devices.",
                ""
            )
            .replace("- Prefer reusing one of the existing collections below when it fits well.", "")
            .replace(
                "\"collection\": \"Single concise collection name\",",
                "\"collections\": [\"granular, specific collection name\"],"
            )

        return buildString {
            append(editablePrompt.trim())
            val req = outputRequirements.trim()
            if (req.isNotEmpty()) {
                append("\n\n")
                append(req)
            }

            val anyMetadataFieldEnabled = includeMetadataContext &&
                (includeFileName || includeLocalPath || includeDateTime || includeLocation || includePeople)
            if (anyMetadataFieldEnabled) {
                append("\n\nMedia metadata context (verified file and app metadata):\n")
                if (includeFileName) {
                    append("File Name - ").append(mediaMetadata.fileName.ifBlank { "Not available" }).append('\n')
                }
                if (includeLocalPath) {
                    append("Local Path - ").append(mediaMetadata.localPath.ifBlank { "Not available" }).append('\n')
                }
                if (includeDateTime) {
                    append("Date and Time - ").append(mediaMetadata.dateTime.ifBlank { "Not available" }).append('\n')
                }
                if (includeLocation) {
                    mediaMetadata.location?.takeIf { it.isNotBlank() }?.let {
                        append("Location - ").append(it).append('\n')
                    }
                }
                if (includePeople) {
                    val namedPeople = mediaMetadata.people
                        .map(String::trim)
                        .filter { it.isNotBlank() && !it.equals("Unknown", ignoreCase = true) }
                        .distinct()
                    if (namedPeople.isNotEmpty()) {
                        append("People - ").append(namedPeople.joinToString(", ")).append('\n')
                    }
                }
            }
        }.trimEnd()
    }

    private fun readMediaPromptMetadata(
        context: Context,
        mediaUri: String,
        includeLocation: Boolean = true,
        includePeople: Boolean = true
    ): AiPromptMediaMetadata {
        val uri = runCatching { Uri.parse(mediaUri) }.getOrNull()
            ?: return AiPromptMediaMetadata()
        val localFile = if (uri.scheme == "file" || uri.scheme == null) {
            runCatching { File(uri.path ?: mediaUri) }.getOrNull()
        } else null

        var displayName: String? = null
        var relativePath: String? = null
        var absolutePath: String? = localFile?.absolutePath
        var dateTakenMillis = 0L
        var dateAddedSeconds = 0L
        var dateModifiedSeconds = 0L
        var mimeType: String? = null

        if (uri.scheme == "content") {
            runCatching {
                val projection = buildList {
                    add(MediaStore.MediaColumns.DISPLAY_NAME)
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                        add(MediaStore.MediaColumns.RELATIVE_PATH)
                    }
                    add(MediaStore.MediaColumns.DATA)
                    add(MediaStore.Images.ImageColumns.DATE_TAKEN)
                    add(MediaStore.MediaColumns.DATE_ADDED)
                    add(MediaStore.MediaColumns.DATE_MODIFIED)
                    add(MediaStore.MediaColumns.MIME_TYPE)
                }.toTypedArray()
                context.contentResolver.query(uri, projection, null, null, null)?.use { cursor ->
                    if (cursor.moveToFirst()) {
                        fun stringValue(column: String): String? {
                            val index = cursor.getColumnIndex(column)
                            return if (index >= 0 && !cursor.isNull(index)) cursor.getString(index) else null
                        }
                        fun longValue(column: String): Long {
                            val index = cursor.getColumnIndex(column)
                            return if (index >= 0 && !cursor.isNull(index)) cursor.getLong(index) else 0L
                        }
                        displayName = stringValue(MediaStore.MediaColumns.DISPLAY_NAME)
                        relativePath = stringValue(MediaStore.MediaColumns.RELATIVE_PATH)
                        absolutePath = stringValue(MediaStore.MediaColumns.DATA)?.takeIf { it.isNotBlank() }
                        dateTakenMillis = longValue(MediaStore.Images.ImageColumns.DATE_TAKEN)
                        dateAddedSeconds = longValue(MediaStore.MediaColumns.DATE_ADDED)
                        dateModifiedSeconds = longValue(MediaStore.MediaColumns.DATE_MODIFIED)
                        mimeType = stringValue(MediaStore.MediaColumns.MIME_TYPE)
                    }
                }
            }
        }

        val fileName = displayName?.takeIf { it.isNotBlank() }
            ?: localFile?.name?.takeIf { it.isNotBlank() }
            ?: uri.lastPathSegment?.substringAfterLast('/')?.takeIf { it.isNotBlank() }
            ?: "Not available"
        val localPath = absolutePath?.takeIf { it.isNotBlank() }
            ?: relativePath?.takeIf { it.isNotBlank() }?.trimEnd('/')?.let { "$it/$fileName" }
            ?: "Not available"

        val exifDateTime = if (dateTakenMillis > 0L) null else readExifDateTime(context, uri)
        val fileModifiedMillis = localFile?.lastModified()?.takeIf { it > 0L } ?: 0L
        val (timestamp, timestampSource) = when {
            dateTakenMillis > 0L -> dateTakenMillis to "capture time"
            exifDateTime != null -> exifDateTime to "EXIF DateTimeOriginal"
            fileModifiedMillis > 0L -> fileModifiedMillis to "file modified time"
            dateModifiedSeconds > 0L -> dateModifiedSeconds * 1000L to "file modified time"
            dateAddedSeconds > 0L -> dateAddedSeconds * 1000L to "MediaStore added time"
            else -> 0L to ""
        }
        val dateTime = if (timestamp > 0L) {
            "${formatPromptDateTime(timestamp)} ($timestampSource)"
        } else {
            "Not available"
        }

        val location = if (includeLocation) {
            runCatching {
                val point = PhotoMapLocationCache.extractLocation(
                    context = context,
                    uriString = mediaUri,
                    isVideo = mimeType?.startsWith("video/", ignoreCase = true) == true
                ) ?: return@runCatching null
                if (!point.latitude.isFinite() || !point.longitude.isFinite() ||
                    point.latitude !in -90.0..90.0 || point.longitude !in -180.0..180.0 ||
                    (point.latitude == 0.0 && point.longitude == 0.0)
                ) {
                    null
                } else {
                    String.format(Locale.US, "%.6f, %.6f", point.latitude, point.longitude)
                }
            }.getOrNull()
        } else {
            null
        }

        val namedPeople = if (includePeople) {
            runCatching {
                FaceClusterStore.getInstance(context).namedPeopleForMedia(
                    mediaUri = mediaUri,
                    engineId = FaceRecognitionSettings.getActiveEngine(context)
                )
            }.getOrDefault(emptyList())
        } else {
            emptyList()
        }

        return AiPromptMediaMetadata(
            fileName = fileName,
            localPath = localPath,
            dateTime = dateTime,
            location = location,
            people = namedPeople
        )
    }

    private fun readExifDateTime(context: Context, uri: Uri): Long? {
        val targetUri = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q && uri.scheme == "content") {
            runCatching { MediaStore.setRequireOriginal(uri) }.getOrDefault(uri)
        } else {
            uri
        }
        val rawDate = runCatching {
            context.contentResolver.openInputStream(targetUri)?.use { stream ->
                val exif = ExifInterface(stream)
                exif.getAttribute(ExifInterface.TAG_DATETIME_ORIGINAL)
                    ?: exif.getAttribute(ExifInterface.TAG_DATETIME)
            }
        }.getOrNull() ?: return null
        val parser = SimpleDateFormat("yyyy:MM:dd HH:mm:ss", Locale.US).apply {
            isLenient = false
        }
        return runCatching { parser.parse(rawDate)?.time }.getOrNull()
    }

    private fun formatPromptDateTime(timestampMillis: Long): String =
        SimpleDateFormat("yyyy-MM-dd HH:mm:ss z", Locale.getDefault()).format(Date(timestampMillis))

    private fun createVisionProbeBitmap(): Bitmap {
        val bitmap = Bitmap.createBitmap(32, 32, Bitmap.Config.ARGB_8888)
        bitmap.eraseColor(Color.rgb(32, 96, 192))
        return bitmap
    }

    fun createVisionProbeJpegBase64(): String {
        val bitmap = createVisionProbeBitmap()
        return try {
            val out = ByteArrayOutputStream()
            bitmap.compress(Bitmap.CompressFormat.JPEG, 90, out)
            Base64.encodeToString(out.toByteArray(), Base64.NO_WRAP)
        } finally {
            bitmap.recycle()
        }
    }

    private fun decodeOrientedScaledBitmap(context: Context, uriString: String, maxDimension: Int = 1024): Bitmap? {
        val uri = Uri.parse(uriString)
        val localFile = if (uri.scheme == null || uri.scheme == ContentResolver.SCHEME_FILE) {
            (uri.path ?: uriString).takeIf { it.isNotBlank() }?.let(::File)?.takeIf { it.isFile }
        } else {
            null
        }
        fun openImageStream(): InputStream? =
            if (localFile != null) FileInputStream(localFile) else context.contentResolver.openInputStream(uri)

        val boundsOpts = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        openImageStream()?.use { input ->
            BitmapFactory.decodeStream(input, null, boundsOpts)
        }
        val origW = boundsOpts.outWidth
        val origH = boundsOpts.outHeight
        if (origW <= 0 || origH <= 0) {
            return decodeVideoFrameScaledBitmap(context, uri, localFile, maxDimension)
        }

        var sampleSize = 1
        while (origW / sampleSize > maxDimension * 2 || origH / sampleSize > maxDimension * 2) {
            sampleSize *= 2
        }

        val decodeOpts = BitmapFactory.Options().apply {
            inSampleSize = sampleSize
            inPreferredConfig = Bitmap.Config.ARGB_8888
        }
        val decoded = openImageStream()?.use { input ->
            BitmapFactory.decodeStream(input, null, decodeOpts)
        } ?: return null

        val orientation = runCatching {
            openImageStream()?.use { input ->
                ExifInterface(input).getAttributeInt(
                    ExifInterface.TAG_ORIENTATION,
                    ExifInterface.ORIENTATION_NORMAL
                )
            }
        }.getOrNull() ?: ExifInterface.ORIENTATION_NORMAL

        val rotated = applyExifOrientation(decoded, orientation)
        val longest = max(rotated.width, rotated.height)
        return if (longest > maxDimension) {
            val scale = maxDimension.toFloat() / longest.toFloat()
            val targetW = (rotated.width * scale).roundToInt().coerceAtLeast(1)
            val targetH = (rotated.height * scale).roundToInt().coerceAtLeast(1)
            Bitmap.createScaledBitmap(rotated, targetW, targetH, true).also {
                if (it !== rotated) rotated.recycle()
            }
        } else {
            rotated
        }
    }

    private fun decodeVideoFrameScaledBitmap(
        context: Context,
        uri: Uri,
        localFile: File?,
        maxDimension: Int
    ): Bitmap? {
        val retriever = android.media.MediaMetadataRetriever()
        return try {
            if (localFile != null) {
                retriever.setDataSource(localFile.absolutePath)
            } else {
                retriever.setDataSource(context, uri)
            }
            val frame = retriever.getFrameAtTime(1_000_000L, android.media.MediaMetadataRetriever.OPTION_CLOSEST_SYNC)
                ?: retriever.getFrameAtTime(0L)
                ?: return null
            val longest = max(frame.width, frame.height)
            if (longest > maxDimension) {
                val scale = maxDimension.toFloat() / longest.toFloat()
                val targetW = (frame.width * scale).roundToInt().coerceAtLeast(1)
                val targetH = (frame.height * scale).roundToInt().coerceAtLeast(1)
                Bitmap.createScaledBitmap(frame, targetW, targetH, true).also {
                    if (it !== frame) frame.recycle()
                }
            } else {
                frame
            }
        } catch (_: Throwable) {
            null
        } finally {
            runCatching { retriever.release() }
        }
    }

    private fun encodeImageToJpegBase64(
        context: Context,
        uriString: String,
        maxDimension: Int = 1024,
        jpegQuality: Int = 82
    ): String? {
        val scaled = decodeOrientedScaledBitmap(context, uriString, maxDimension.coerceIn(384, 2048)) ?: return null
        return try {
            val out = ByteArrayOutputStream()
            scaled.compress(Bitmap.CompressFormat.JPEG, jpegQuality.coerceIn(40, 100), out)
            Base64.encodeToString(out.toByteArray(), Base64.NO_WRAP)
        } finally {
            scaled.recycle()
        }
    }

    private fun applyExifOrientation(bitmap: Bitmap, orientation: Int): Bitmap {
        val matrix = Matrix()
        when (orientation) {
            ExifInterface.ORIENTATION_ROTATE_90 -> matrix.postRotate(90f)
            ExifInterface.ORIENTATION_ROTATE_180 -> matrix.postRotate(180f)
            ExifInterface.ORIENTATION_ROTATE_270 -> matrix.postRotate(270f)
            ExifInterface.ORIENTATION_FLIP_HORIZONTAL -> matrix.preScale(-1f, 1f)
            ExifInterface.ORIENTATION_FLIP_VERTICAL -> matrix.preScale(1f, -1f)
            ExifInterface.ORIENTATION_TRANSPOSE -> {
                matrix.postRotate(90f)
                matrix.postScale(-1f, 1f)
            }
            ExifInterface.ORIENTATION_TRANSVERSE -> {
                matrix.postRotate(270f)
                matrix.postScale(-1f, 1f)
            }
            else -> return bitmap
        }
        return runCatching {
            Bitmap.createBitmap(bitmap, 0, 0, bitmap.width, bitmap.height, matrix, true).also {
                if (it !== bitmap) bitmap.recycle()
            }
        }.getOrDefault(bitmap)
    }
}

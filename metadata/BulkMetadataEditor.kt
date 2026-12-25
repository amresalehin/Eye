package com.amresalehin.emregallery.studio.metadata

import android.content.Context
import com.amresalehin.emregallery.core.catalog.MediaItem
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * Bulk metadata processor for multi-select operations:
 * - Batch date/time shift or exact date assignment
 * - Batch GPS set or strip
 * - Batch author/copyright/rating/label/keywords/preset application
 * - Copy & paste selective metadata template from a source photo to many items
 * - Batch Google Takeout `.json` bake into EXIF/XMP
 * - Batch Emre intelligence export to `.xmp` sidecars
 */
object BulkMetadataEditor {

    data class BulkEditResult(
        val batchId: String,
        val totalItems: Int,
        val succeeded: Int,
        val failed: Int,
        val c2paSkipped: Int,
        val needsPermissionUris: List<String> = emptyList(),
        val summary: String = ""
    )

    suspend fun applyBulkPatch(
        context: Context,
        items: List<MediaItem>,
        patch: MetadataEditPatch,
        onProgress: ((completed: Int, total: Int) -> Unit)? = null
    ): BulkEditResult = withContext(Dispatchers.IO) {
        val batchId = MetadataUndoStore.getInstance(context).newBatchId()
        val summary = "${MetadataWriteEngine.summarizePatch(patch)} (${items.size} items)"
        var ok = 0
        var fail = 0
        var c2pa = 0
        val needsPerm = ArrayList<String>()

        items.forEachIndexed { index, item ->
            when (val outcome = MetadataWriteEngine.applyEdit(context, item, patch, batchId, summary, recordUndo = true)) {
                is MetadataWriteOutcome.Success -> ok++
                is MetadataWriteOutcome.NeedsC2paConfirmation -> c2pa++
                is MetadataWriteOutcome.NeedsScopedStoragePermission -> needsPerm.addAll(outcome.mediaUris)
                is MetadataWriteOutcome.Failure -> fail++
            }
            onProgress?.invoke(index + 1, items.size)
        }

        if (ok > 0) {
            MetadataSyncEvents.notifyBatchMutated(items.map { it.uri })
        }

        BulkEditResult(
            batchId = batchId,
            totalItems = items.size,
            succeeded = ok,
            failed = fail,
            c2paSkipped = c2pa,
            needsPermissionUris = needsPerm,
            summary = summary
        )
    }

    /**
     * Copies selected metadata fields from [sourceItem] into a reusable [MetadataEditPatch].
     */
    fun buildCopyMetadataPatch(
        context: Context,
        sourceItem: MediaItem,
        copyGps: Boolean = true,
        copyDate: Boolean = false,
        copyAuthorCopyright: Boolean = true,
        copyKeywords: Boolean = true,
        copyRatingLabel: Boolean = true,
        writeMode: MetadataWriteMode = MetadataWriteMode.AUTO
    ): MetadataEditPatch {
        val src = UnifiedMetadataExtractor.extract(context, sourceItem, includeAllTags = false)
        return MetadataEditPatch(
            author = if (copyAuthorCopyright && src.author.isNotBlank()) src.author else null,
            copyright = if (copyAuthorCopyright && src.copyright.isNotBlank()) src.copyright else null,
            keywordsAdd = if (copyKeywords) src.keywords else emptyList(),
            rating = if (copyRatingLabel) src.rating else null,
            label = if (copyRatingLabel && src.label.isNotBlank()) src.label else null,
            setCaptureDateMillis = if (copyDate) src.captureDateMillis else null,
            setLatitude = if (copyGps) src.latitude else null,
            setLongitude = if (copyGps) src.longitude else null,
            setAltitudeMeters = if (copyGps) src.altitudeMeters else null,
            city = if (copyGps && src.city.isNotBlank()) src.city else null,
            state = if (copyGps && src.state.isNotBlank()) src.state else null,
            country = if (copyGps && src.country.isNotBlank()) src.country else null,
            writeMode = writeMode
        )
    }

    /**
     * Batch-bakes companion Google Takeout `.json` sidecars into EXIF/XMP for all matching items.
     */
    suspend fun bakeTakeoutSidecars(
        context: Context,
        items: List<MediaItem>,
        writeMode: MetadataWriteMode = MetadataWriteMode.AUTO,
        onProgress: ((completed: Int, total: Int) -> Unit)? = null
    ): BulkEditResult = withContext(Dispatchers.IO) {
        val batchId = MetadataUndoStore.getInstance(context).newBatchId()
        val summary = "Bake Takeout JSON (${items.size} items)"
        var ok = 0
        var fail = 0
        var c2pa = 0
        val needsPerm = ArrayList<String>()

        items.forEachIndexed { index, item ->
            val patch = SidecarSyncManager.buildTakeoutBakePatch(context, item, writeMode)
            if (patch != null) {
                when (val outcome = MetadataWriteEngine.applyEdit(context, item, patch, batchId, summary, recordUndo = true)) {
                    is MetadataWriteOutcome.Success -> ok++
                    is MetadataWriteOutcome.NeedsC2paConfirmation -> c2pa++
                    is MetadataWriteOutcome.NeedsScopedStoragePermission -> needsPerm.addAll(outcome.mediaUris)
                    is MetadataWriteOutcome.Failure -> fail++
                }
            }
            onProgress?.invoke(index + 1, items.size)
        }

        BulkEditResult(
            batchId = batchId,
            totalItems = items.size,
            succeeded = ok,
            failed = fail,
            c2paSkipped = c2pa,
            needsPermissionUris = needsPerm,
            summary = summary
        )
    }
}

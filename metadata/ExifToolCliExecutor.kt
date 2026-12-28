package com.amresalehin.emregallery.studio.metadata

import android.content.Context
import com.amresalehin.emregallery.core.catalog.MediaItem
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.util.Locale

/**
 * Executes ExifTool CLI commands, parsed command plans, and incremental timestamp sequences.
 */
internal object ExifToolCliExecutor {

    suspend fun executeCliCommand(
        context: Context,
        items: List<MediaItem>,
        rawCommand: String,
        writeMode: MetadataWriteMode = MetadataWriteMode.AUTO,
        onProgress: ((Int, Int) -> Unit)? = null
    ): ExifToolEngine.CliExecutionOutcome = withContext(Dispatchers.IO) {
        val tokens = ExifToolDateAndArgParser.tokenizeArgs(rawCommand.trim()).let {
            if (it.firstOrNull()?.equals("exiftool", ignoreCase = true) == true) it.drop(1) else it
        }
        if (RealExifToolBridge.isAvailable(context) && writeMode != MetadataWriteMode.SIDECAR_ONLY && tokens.isNotEmpty()) {
            val batchId = MetadataUndoStore.getInstance(context).newBatchId()
            val res = RealExifToolBridge.executeCliOnItems(context, items, tokens, onProgress = onProgress)
            val bulk = BulkMetadataEditor.BulkEditResult(
                batchId = batchId,
                totalItems = items.size,
                succeeded = if (res.isSuccess) items.size else 0,
                failed = if (res.isSuccess) 0 else items.size,
                c2paSkipped = 0,
                summary = "ExifTool: ${tokens.take(3).joinToString(" ")}"
            )
            return@withContext ExifToolEngine.CliExecutionOutcome(
                usedRealExifTool = true,
                bulkResult = bulk,
                stdout = res.stdout.trim(),
                stderr = res.stderr.trim()
            )
        }
        val plan = ExifToolCommandParser.parseCommand(rawCommand, writeMode)
        val bulk = executeCommandPlan(context, items, plan, onProgress)
        ExifToolEngine.CliExecutionOutcome(
            usedRealExifTool = false,
            bulkResult = bulk,
            stdout = plan.actions.joinToString("\n"),
            stderr = plan.warnings.joinToString("\n")
        )
    }

    suspend fun executeCommandPlan(
        context: Context,
        items: List<MediaItem>,
        plan: ExifToolEngine.ExifToolCommandPlan,
        onProgress: ((Int, Int) -> Unit)? = null
    ): BulkMetadataEditor.BulkEditResult = withContext(Dispatchers.IO) {
        if (!plan.parseDateFromFilename) {
            return@withContext BulkMetadataEditor.applyBulkPatch(context, items, plan.patch, onProgress)
        }
        val batchId = MetadataUndoStore.getInstance(context).newBatchId()
        val summary = "ExifTool: ${plan.actions.take(2).joinToString(", ")} (${items.size} items)"
        var ok = 0
        var fail = 0
        var c2pa = 0
        val needsPerm = ArrayList<String>()

        items.forEachIndexed { idx, item ->
            val parsedDate = ExifToolDateAndArgParser.parseDateFromFilename(item.name)
            val itemPatch = if (parsedDate != null) {
                plan.patch.copy(setCaptureDateMillis = parsedDate)
            } else {
                plan.patch
            }
            if (itemPatch.hasAnyChange) {
                when (val out = MetadataWriteEngine.applyEdit(context, item, itemPatch, batchId, summary, recordUndo = true)) {
                    is MetadataWriteOutcome.Success -> ok++
                    is MetadataWriteOutcome.NeedsC2paConfirmation -> c2pa++
                    is MetadataWriteOutcome.NeedsScopedStoragePermission -> needsPerm.addAll(out.mediaUris)
                    is MetadataWriteOutcome.Failure -> fail++
                }
            }
            onProgress?.invoke(idx + 1, items.size)
        }

        if (ok > 0) MetadataSyncEvents.notifyBatchMutated(items.map { it.uri })
        BulkMetadataEditor.BulkEditResult(batchId, items.size, ok, fail, c2pa, needsPerm, summary)
    }

    /**
     * Applies sequential incremental timestamps (`startMillis + index * stepSeconds * 1000`)
     * to [items] in one undoable batch — ideal for undated photo archives.
     */
    suspend fun applyIncrementalTimestamps(
        context: Context,
        items: List<MediaItem>,
        startMillis: Long,
        stepSeconds: Long,
        timezoneOffset: String = "",
        sortOrder: ExifToolEngine.IncrementalSortOrder = ExifToolEngine.IncrementalSortOrder.NAME_ASC,
        writeMode: MetadataWriteMode = MetadataWriteMode.AUTO,
        onProgress: ((Int, Int) -> Unit)? = null
    ): BulkMetadataEditor.BulkEditResult = withContext(Dispatchers.IO) {
        val sorted = when (sortOrder) {
            ExifToolEngine.IncrementalSortOrder.NAME_ASC -> items.sortedBy { it.name.lowercase(Locale.ROOT) }
            ExifToolEngine.IncrementalSortOrder.NAME_DESC -> items.sortedByDescending { it.name.lowercase(Locale.ROOT) }
            ExifToolEngine.IncrementalSortOrder.CURRENT_DATE -> items.sortedBy { it.dateTakenMillis }
        }
        val batchId = MetadataUndoStore.getInstance(context).newBatchId()
        val summary = "Incremental dates (+${stepSeconds}s, ${sorted.size} items)"
        var ok = 0
        var fail = 0
        var c2pa = 0
        val needsPerm = ArrayList<String>()

        sorted.forEachIndexed { idx, item ->
            val targetMillis = startMillis + idx * stepSeconds * 1000L
            val patch = MetadataEditPatch(
                setCaptureDateMillis = targetMillis,
                setTimezoneOffset = timezoneOffset.trim().takeIf { it.isNotEmpty() },
                writeMode = writeMode
            )
            when (val out = MetadataWriteEngine.applyEdit(context, item, patch, batchId, summary, recordUndo = true)) {
                is MetadataWriteOutcome.Success -> ok++
                is MetadataWriteOutcome.NeedsC2paConfirmation -> c2pa++
                is MetadataWriteOutcome.NeedsScopedStoragePermission -> needsPerm.addAll(out.mediaUris)
                is MetadataWriteOutcome.Failure -> fail++
            }
            onProgress?.invoke(idx + 1, sorted.size)
        }

        if (ok > 0) MetadataSyncEvents.notifyBatchMutated(sorted.map { it.uri })
        BulkMetadataEditor.BulkEditResult(batchId, sorted.size, ok, fail, c2pa, needsPerm, summary)
    }
}

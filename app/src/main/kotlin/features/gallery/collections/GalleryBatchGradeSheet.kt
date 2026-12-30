package com.amresalehin.emre.gallery.collections

import android.net.Uri
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.AutoAwesome
import androidx.compose.material.icons.outlined.Check
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material3.BottomSheetDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.amresalehin.emre.core.catalog.MediaItem
import com.amresalehin.emre.imagestudio.BatchEditProgress
import com.amresalehin.emre.imagestudio.ImageStudioEngine
import com.amresalehin.emre.imagestudio.OutputImageFormat
import com.amresalehin.emre.imagestudio.ResizeConvertOptions
import com.amresalehin.emre.imagestudio.ResizeMode
import com.amresalehin.emre.imagestudio.StudioEditSnapshot
import com.amresalehin.emre.imagestudio.develop.DevelopCopyGroup
import com.amresalehin.emre.imagestudio.develop.DevelopLutRegistry
import com.amresalehin.emre.imagestudio.develop.EmreDevelopPresets
import com.amresalehin.emre.imagestudio.develop.EmreDevelopRecipeClipboard
import com.amresalehin.emre.imagestudio.develop.EmreDevelopSettings
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.math.roundToInt
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob

/**
 * Pure helper utilities for batch-grading multiple Gallery photos with a copied
 * Emre Develop look or a built-in Develop preset.
 */
object GalleryBatchGradeHelper {

    fun buildBatchSnapshot(
        recipe: EmreDevelopSettings,
        selectedGroups: Set<DevelopCopyGroup>
    ): StudioEditSnapshot {
        val merged = EmreDevelopSettings().mergeFrom(recipe, selectedGroups)
        return StudioEditSnapshot(develop = merged)
    }

    fun describeActiveGroups(groups: Set<DevelopCopyGroup>): String {
        if (groups.isEmpty()) return "No adjustments selected"
        return DevelopCopyGroup.entries
            .filter { it in groups }
            .joinToString(" · ") { it.label }
    }

    fun defaultResizeOptions(
        format: OutputImageFormat = OutputImageFormat.JPEG,
        quality: Int = 92
    ): ResizeConvertOptions = ResizeConvertOptions(
        mode = ResizeMode.KEEP_SIZE,
        format = format,
        quality = quality.coerceIn(60, 100),
        preserveExif = true
    )
}

/**
 * Monochrome bottom sheet triggered from Gallery multi-select to paste a copied
 * Emre Develop look (or apply a built-in Develop preset) across multiple photos at once,
 * with selective group toggles (Light, Color & WB, Curve, Grading, Effects, Detail, LUT, Optics).
 */
@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun GalleryBatchGradeBottomSheet(
    selectedItems: List<MediaItem>,
    onDismiss: () -> Unit,
    onCompleted: (summary: String) -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)

    val images = remember(selectedItems) {
        GalleryBatchExportHelper.filterExportableImages(selectedItems)
    }

    var clipboardLoaded by remember { mutableStateOf(false) }
    var copiedRecipe by remember { mutableStateOf(EmreDevelopRecipeClipboard.copiedRecipe) }
    var copiedSourceName by remember { mutableStateOf(EmreDevelopRecipeClipboard.copiedSourceName) }

    LaunchedEffect(Unit) {
        if (copiedRecipe == null) {
            withContext(Dispatchers.IO) {
                EmreDevelopRecipeClipboard.loadFromPrefs(context)
            }
            copiedRecipe = EmreDevelopRecipeClipboard.copiedRecipe
            copiedSourceName = EmreDevelopRecipeClipboard.copiedSourceName
        }
        clipboardLoaded = true
    }

    var useCopiedLook by remember(copiedRecipe) { mutableStateOf(copiedRecipe != null) }
    var selectedPresetId by remember {
        mutableStateOf(EmreDevelopPresets.ALL.firstOrNull()?.id)
    }

    val activeSourceRecipe: EmreDevelopSettings = remember(useCopiedLook, copiedRecipe, selectedPresetId) {
        if (useCopiedLook && copiedRecipe != null) {
            copiedRecipe!!
        } else {
            val preset = EmreDevelopPresets.ALL.firstOrNull { it.id == selectedPresetId }
                ?: EmreDevelopPresets.ALL.first()
            EmreDevelopPresets.applyScaled(preset, 100f)
        }
    }

    var selectedGroups by remember(activeSourceRecipe) {
        val active = activeSourceRecipe.activeCopyGroups()
        mutableStateOf(if (active.isNotEmpty()) active else DevelopCopyGroup.entries.toSet())
    }

    var outputFormat by remember { mutableStateOf(OutputImageFormat.JPEG) }
    var quality by remember { mutableIntStateOf(92) }
    var isApplying by remember { mutableStateOf(false) }
    var progress by remember { mutableStateOf<BatchEditProgress?>(null) }
    var errorMessage by remember { mutableStateOf<String?>(null) }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = MaterialTheme.colorScheme.surface,
        contentColor = MaterialTheme.colorScheme.onSurface,
        dragHandle = { BottomSheetDefaults.DragHandle() }
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp)
                .padding(bottom = 20.dp)
                .testTag("gallery_batch_grade_sheet"),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            // Header
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "Batch Grade",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.SemiBold,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                    Text(
                        text = "${images.size} ${if (images.size == 1) "photo" else "photos"} selected",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                IconButton(onClick = onDismiss, modifier = Modifier.size(36.dp)) {
                    Icon(
                        imageVector = Icons.Outlined.Close,
                        contentDescription = "Close",
                        modifier = Modifier.size(20.dp)
                    )
                }
            }

            // Look source switcher: Copied Look vs Presets
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                BatchGradeTogglePill(
                    label = if (copiedSourceName.isNotBlank()) "Copied Look" else "Copied Look",
                    selected = useCopiedLook && copiedRecipe != null,
                    enabled = copiedRecipe != null && !isApplying,
                    onClick = {
                        useCopiedLook = true
                        errorMessage = null
                    },
                    modifier = Modifier.weight(1f)
                )
                BatchGradeTogglePill(
                    label = "Develop Presets",
                    selected = !useCopiedLook || copiedRecipe == null,
                    enabled = !isApplying,
                    onClick = {
                        useCopiedLook = false
                        errorMessage = null
                    },
                    modifier = Modifier.weight(1f)
                )
            }

            if (useCopiedLook && copiedRecipe != null) {
                Surface(
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(16.dp),
                    color = MaterialTheme.colorScheme.surfaceContainerLow,
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
                ) {
                    Column(
                        modifier = Modifier.padding(14.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        Text(
                            text = if (copiedSourceName.isNotBlank()) {
                                "Copied from $copiedSourceName"
                            } else {
                                "Copied Develop Look"
                            },
                            style = MaterialTheme.typography.labelLarge,
                            fontWeight = FontWeight.SemiBold,
                            color = MaterialTheme.colorScheme.onSurface
                        )
                        Text(
                            text = GalleryBatchGradeHelper.describeActiveGroups(copiedRecipe!!.activeCopyGroups()),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            } else {
                if (clipboardLoaded && copiedRecipe == null) {
                    Text(
                        text = "Tip: Copy a Develop look in Photo Studio to paste it here, or pick a preset below.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    EmreDevelopPresets.ALL.forEach { preset ->
                        BatchGradeChip(
                            label = preset.name,
                            selected = preset.id == selectedPresetId,
                            enabled = !isApplying,
                            onClick = { selectedPresetId = preset.id }
                        )
                    }
                }
            }

            // Selective adjustment groups
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    text = "Adjustments to apply",
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    DevelopCopyGroup.entries.forEach { group ->
                        val isSelected = group in selectedGroups
                        BatchGradeChip(
                            label = group.label,
                            selected = isSelected,
                            enabled = !isApplying,
                            onClick = {
                                selectedGroups = if (isSelected) selectedGroups - group else selectedGroups + group
                            }
                        )
                    }
                }
            }

            // Output format & quality
            Surface(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(16.dp),
                color = MaterialTheme.colorScheme.surfaceContainerLow,
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
            ) {
                Column(
                    modifier = Modifier.padding(14.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Text(
                            text = "Output format",
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            listOf(
                                OutputImageFormat.JPEG,
                                OutputImageFormat.PNG,
                                OutputImageFormat.WEBP_LOSSY
                            ).forEach { fmt ->
                                BatchGradeChip(
                                    label = fmt.label,
                                    selected = outputFormat == fmt,
                                    enabled = !isApplying,
                                    onClick = { outputFormat = fmt }
                                )
                            }
                        }
                    }

                    if (outputFormat.supportsQuality) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Text(
                                text = "Quality",
                                style = MaterialTheme.typography.labelMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                            Text(
                                text = "$quality%",
                                style = MaterialTheme.typography.labelMedium,
                                color = MaterialTheme.colorScheme.onSurface
                            )
                        }
                        Slider(
                            value = quality.toFloat(),
                            onValueChange = { quality = it.roundToInt() },
                            valueRange = 60f..100f,
                            enabled = !isApplying
                        )
                    }
                }
            }

            if (isApplying) {
                val p = progress
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(
                        text = if (p != null && p.total > 0) {
                            "Grading ${p.current} of ${p.total}…"
                        } else {
                            "Applying Develop look…"
                        },
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    if (p != null && p.total > 0) {
                        LinearProgressIndicator(
                            progress = { (p.current.toFloat() / p.total.toFloat()).coerceIn(0f, 1f) },
                            modifier = Modifier.fillMaxWidth(),
                            color = MaterialTheme.colorScheme.onSurface
                        )
                    } else {
                        LinearProgressIndicator(
                            modifier = Modifier.fillMaxWidth(),
                            color = MaterialTheme.colorScheme.onSurface
                        )
                    }
                }
            }

            if (errorMessage != null) {
                Text(
                    text = errorMessage ?: "",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.error
                )
            }

            // Apply primary CTA
            val canApply = !isApplying && images.isNotEmpty() && selectedGroups.isNotEmpty()
            Surface(
                shape = CircleShape,
                color = if (canApply) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.surfaceContainerHighest,
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable(enabled = canApply) {
                        GalleryBatchGradeBgScope.launch {
                            isApplying = true
                            errorMessage = null
                            progress = null
                            val outcome = runCatching {
                                val snapshot = GalleryBatchGradeHelper.buildBatchSnapshot(
                                    recipe = activeSourceRecipe,
                                    selectedGroups = selectedGroups
                                )
                                // Ensure custom LUT is loaded in DevelopLutRegistry before batch rendering
                                val lutUriStr = snapshot.develop.lut.uri
                                if (!lutUriStr.isNullOrBlank() && DevelopLutRegistry.resolve(lutUriStr) == null) {
                                    withContext(Dispatchers.IO) {
                                        runCatching {
                                            DevelopLutRegistry.loadAndRegister(
                                                context = context,
                                                uri = Uri.parse(lutUriStr),
                                                fileName = snapshot.develop.lut.name.ifBlank { null }
                                            )
                                        }
                                    }
                                }
                                ImageStudioEngine.runBatchEdit(
                                    context = context,
                                    items = images,
                                    snapshot = snapshot,
                                    resizeOptions = GalleryBatchGradeHelper.defaultResizeOptions(
                                        format = outputFormat,
                                        quality = quality
                                    ),
                                    onProgress = { p -> progress = p }
                                )
                            }
                            isApplying = false
                            outcome
                                .onSuccess { res ->
                                    onCompleted(res.summary)
                                    onDismiss()
                                }
                                .onFailure { err ->
                                    errorMessage = err.message ?: "Batch grading failed."
                                }
                        }
                    }
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(vertical = 12.dp),
                    horizontalArrangement = Arrangement.Center,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Icon(
                        imageVector = Icons.Outlined.AutoAwesome,
                        contentDescription = null,
                        tint = if (canApply) MaterialTheme.colorScheme.surface else MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.size(18.dp)
                    )
                    Spacer(Modifier.size(8.dp))
                    Text(
                        text = "Apply Look to ${images.size} ${if (images.size == 1) "Photo" else "Photos"}",
                        style = MaterialTheme.typography.labelLarge,
                        fontWeight = FontWeight.SemiBold,
                        color = if (canApply) MaterialTheme.colorScheme.surface else MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
        }
    }
}

@Composable
private fun BatchGradeTogglePill(
    label: String,
    selected: Boolean,
    enabled: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    Surface(
        shape = CircleShape,
        color = if (selected) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.surfaceContainerLow,
        border = if (selected) null else BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
        modifier = modifier.clickable(enabled = enabled, onClick = onClick)
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(vertical = 9.dp),
            horizontalArrangement = Arrangement.Center,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = label,
                style = MaterialTheme.typography.labelMedium,
                fontWeight = FontWeight.SemiBold,
                color = if (selected) MaterialTheme.colorScheme.surface else MaterialTheme.colorScheme.onSurface
            )
        }
    }
}

@Composable
private fun BatchGradeChip(
    label: String,
    selected: Boolean,
    enabled: Boolean,
    onClick: () -> Unit
) {
    Surface(
        shape = CircleShape,
        color = if (selected) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.surfaceContainerLow,
        border = if (selected) null else BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
        modifier = Modifier.clickable(enabled = enabled, onClick = onClick)
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 7.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            if (selected) {
                Icon(
                    imageVector = Icons.Outlined.Check,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.surface,
                    modifier = Modifier.size(14.dp)
                )
            }
            Text(
                text = label,
                style = MaterialTheme.typography.labelMedium,
                fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
                color = if (selected) MaterialTheme.colorScheme.surface else MaterialTheme.colorScheme.onSurface
            )
        }
    }
}

private val GalleryBatchGradeBgScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

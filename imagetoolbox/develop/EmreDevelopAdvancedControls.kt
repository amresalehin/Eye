package com.amresalehin.emregallery.studio.imagetoolbox.develop

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Restore
import androidx.compose.material.icons.outlined.Visibility
import androidx.compose.material.icons.outlined.VisibilityOff
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.amresalehin.emregallery.files.explorer.CenteredScrollablePillRow
import com.amresalehin.emregallery.studio.imagetoolbox.ToolboxAdaptivePillRow
import com.amresalehin.emregallery.studio.imagetoolbox.ToolboxPillChip
import com.amresalehin.emregallery.studio.imagetoolbox.ToolboxSliderRow
import java.util.Locale
import kotlin.math.roundToInt

@Composable
internal fun SectionToggleHeader(
    title: String,
    sectionId: String,
    settings: EmreDevelopSettings,
    onChange: (EmreDevelopSettings) -> Unit,
    onReset: (() -> Unit)? = null
) {
    val enabled = settings.sectionEnabled(sectionId)
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(
            text = title,
            style = MaterialTheme.typography.titleSmall,
            fontWeight = FontWeight.SemiBold,
            color = MaterialTheme.colorScheme.onSurface
        )
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
            if (onReset != null) {
                ToolboxPillChip(
                    label = "Reset",
                    selected = false,
                    icon = Icons.Outlined.Restore,
                    onClick = onReset
                )
            }
            ToolboxPillChip(
                label = if (enabled) "On" else "Off",
                selected = enabled,
                icon = if (enabled) Icons.Outlined.Visibility else Icons.Outlined.VisibilityOff,
                onClick = { onChange(settings.withSectionToggled(sectionId)) }
            )
        }
    }
}

@Composable
private fun AdvCard(
    modifier: Modifier = Modifier,
    content: @Composable () -> Unit
) {
    Surface(
        shape = RoundedCornerShape(18.dp),
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f)),
        modifier = modifier.fillMaxWidth()
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 14.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            content()
        }
    }
}

@Composable
internal fun PointColorSection(
    settings: EmreDevelopSettings,
    onChange: (EmreDevelopSettings) -> Unit
) {
    var selectedId by remember(settings.pointColors.size) {
        mutableLongStateOf(settings.pointColors.lastOrNull()?.id ?: -1L)
    }
    val selected = settings.pointColors.firstOrNull { it.id == selectedId } ?: settings.pointColors.firstOrNull()

    AdvCard {
        SectionToggleHeader(
            title = "Point Color",
            sectionId = "pointColor",
            settings = settings,
            onChange = onChange,
            onReset = if (settings.pointColors.isNotEmpty()) {
                { onChange(settings.copy(pointColors = emptyList())) }
            } else null
        )

        CenteredScrollablePillRow(
            modifier = Modifier.fillMaxWidth(),
            spacing = 8.dp,
            outlinedRow = true
        ) {
            if (settings.pointColors.size < 8) {
                ToolboxPillChip(
                    label = "+ Swatch",
                    selected = false,
                    onClick = {
                        val nextId = System.nanoTime()
                        val defaultHue = ((settings.pointColors.size * 45) % 360).toFloat()
                        val entry = PointColorEntry(id = nextId, targetHueDeg = defaultHue)
                        selectedId = nextId
                        onChange(settings.copy(pointColors = settings.pointColors + entry))
                    }
                )
            }
            settings.pointColors.forEach { entry ->
                ToolboxPillChip(
                    label = "${entry.targetHueDeg.roundToInt()}°",
                    selected = selected?.id == entry.id,
                    onClick = { selectedId = entry.id }
                )
            }
        }

        if (selected != null) {
            fun update(next: PointColorEntry) {
                onChange(settings.copy(pointColors = settings.pointColors.map { if (it.id == next.id) next else it }))
            }
            ToolboxSliderRow(
                label = "Target Hue",
                value = selected.targetHueDeg,
                valueRange = 0f..360f,
                valueText = "${selected.targetHueDeg.roundToInt()}°",
                onValueChange = { update(selected.copy(targetHueDeg = it)) }
            )
            ToolboxSliderRow(
                label = "Hue Shift",
                value = selected.hueShift,
                valueRange = -100f..100f,
                valueText = "${selected.hueShift.roundToInt()}",
                onValueChange = { update(selected.copy(hueShift = it)) }
            )
            ToolboxSliderRow(
                label = "Saturation Shift",
                value = selected.satShift,
                valueRange = -100f..100f,
                valueText = "${selected.satShift.roundToInt()}",
                onValueChange = { update(selected.copy(satShift = it)) }
            )
            ToolboxSliderRow(
                label = "Luminance Shift",
                value = selected.lumShift,
                valueRange = -100f..100f,
                valueText = "${selected.lumShift.roundToInt()}",
                onValueChange = { update(selected.copy(lumShift = it)) }
            )
            ToolboxSliderRow(
                label = "Range",
                value = selected.range,
                valueRange = 10f..100f,
                valueText = "${selected.range.roundToInt()}",
                onValueChange = { update(selected.copy(range = it)) }
            )
            ToolboxPillChip(
                label = "Remove Swatch",
                selected = false,
                onClick = {
                    val remaining = settings.pointColors.filterNot { it.id == selected.id }
                    selectedId = remaining.lastOrNull()?.id ?: -1L
                    onChange(settings.copy(pointColors = remaining))
                }
            )
        }
    }
}

@Composable
internal fun MasksSection(
    settings: EmreDevelopSettings,
    onChange: (EmreDevelopSettings) -> Unit
) {
    var selectedMaskId by remember(settings.masks.size) {
        mutableLongStateOf(settings.masks.lastOrNull()?.id ?: -1L)
    }
    val activeMask = settings.masks.firstOrNull { it.id == selectedMaskId } ?: settings.masks.firstOrNull()

    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        AdvCard {
            SectionToggleHeader(
                title = "Masks",
                sectionId = "masks",
                settings = settings,
                onChange = onChange,
                onReset = if (settings.masks.isNotEmpty()) {
                    { onChange(settings.copy(masks = emptyList())) }
                } else null
            )

            CenteredScrollablePillRow(
                modifier = Modifier.fillMaxWidth(),
                spacing = 8.dp,
                outlinedRow = true
            ) {
                MaskShapeKind.entries.forEach { kind ->
                    ToolboxPillChip(
                        label = "+ ${kind.label}",
                        selected = false,
                        onClick = {
                            val id = System.nanoTime()
                            val count = settings.masks.count { it.kind == kind } + 1
                            val layer = DevelopMaskLayer(
                                id = id,
                                name = "${kind.label} $count",
                                kind = kind
                            )
                            selectedMaskId = id
                            onChange(settings.copy(masks = settings.masks + layer))
                        }
                    )
                }
            }

            if (settings.masks.isNotEmpty()) {
                CenteredScrollablePillRow(
                    modifier = Modifier.fillMaxWidth(),
                    spacing = 8.dp,
                    outlinedRow = true
                ) {
                    settings.masks.forEach { m ->
                        ToolboxPillChip(
                            label = m.name,
                            selected = activeMask?.id == m.id,
                            onClick = { selectedMaskId = m.id }
                        )
                    }
                }
            }
        }

        if (activeMask != null) {
            fun updateMask(next: DevelopMaskLayer) {
                onChange(settings.copy(masks = settings.masks.map { if (it.id == next.id) next else it }))
            }
            AdvCard {
                CenteredScrollablePillRow(
                    modifier = Modifier.fillMaxWidth(),
                    spacing = 8.dp,
                    outlinedRow = true
                ) {
                    ToolboxPillChip(
                        label = if (activeMask.enabled) "Active" else "Hidden",
                        selected = activeMask.enabled,
                        onClick = { updateMask(activeMask.copy(enabled = !activeMask.enabled)) }
                    )
                    ToolboxPillChip(
                        label = "Invert",
                        selected = activeMask.inverted,
                        onClick = { updateMask(activeMask.copy(inverted = !activeMask.inverted)) }
                    )
                    ToolboxPillChip(
                        label = "Delete",
                        selected = false,
                        onClick = {
                            val remaining = settings.masks.filterNot { it.id == activeMask.id }
                            selectedMaskId = remaining.lastOrNull()?.id ?: -1L
                            onChange(settings.copy(masks = remaining))
                        }
                    )
                }

                ToolboxSliderRow(
                    label = "Opacity",
                    value = activeMask.opacity,
                    valueRange = 0f..100f,
                    valueText = "${activeMask.opacity.roundToInt()}%",
                    onValueChange = { updateMask(activeMask.copy(opacity = it)) }
                )

                when (activeMask.kind) {
                    MaskShapeKind.LINEAR_GRADIENT -> {
                        ToolboxSliderRow(
                            label = "Reach",
                            value = activeMask.y1,
                            valueRange = 0.05f..1.0f,
                            valueText = "${(activeMask.y1 * 100f).roundToInt()}%",
                            onValueChange = { updateMask(activeMask.copy(y1 = it)) }
                        )
                    }
                    MaskShapeKind.RADIAL_GRADIENT -> {
                        ToolboxSliderRow(
                            label = "Center X",
                            value = activeMask.x0,
                            valueRange = 0f..1f,
                            valueText = "${(activeMask.x0 * 100f).roundToInt()}%",
                            onValueChange = { updateMask(activeMask.copy(x0 = it)) }
                        )
                        ToolboxSliderRow(
                            label = "Center Y",
                            value = activeMask.y0,
                            valueRange = 0f..1f,
                            valueText = "${(activeMask.y0 * 100f).roundToInt()}%",
                            onValueChange = { updateMask(activeMask.copy(y0 = it)) }
                        )
                        ToolboxSliderRow(
                            label = "Radius",
                            value = activeMask.radiusX,
                            valueRange = 0.05f..0.85f,
                            valueText = "${(activeMask.radiusX * 100f).roundToInt()}%",
                            onValueChange = { updateMask(activeMask.copy(radiusX = it, radiusY = it)) }
                        )
                        ToolboxSliderRow(
                            label = "Feather",
                            value = activeMask.feather,
                            valueRange = 5f..100f,
                            valueText = "${activeMask.feather.roundToInt()}%",
                            onValueChange = { updateMask(activeMask.copy(feather = it)) }
                        )
                    }
                    MaskShapeKind.LUMINANCE_RANGE -> {
                        ToolboxSliderRow(
                            label = "Luma Min",
                            value = activeMask.rangeMin,
                            valueRange = 0f..0.95f,
                            valueText = "${(activeMask.rangeMin * 100f).roundToInt()}%",
                            onValueChange = { updateMask(activeMask.copy(rangeMin = it.coerceAtMost(activeMask.rangeMax - 0.05f))) }
                        )
                        ToolboxSliderRow(
                            label = "Luma Max",
                            value = activeMask.rangeMax,
                            valueRange = 0.05f..1f,
                            valueText = "${(activeMask.rangeMax * 100f).roundToInt()}%",
                            onValueChange = { updateMask(activeMask.copy(rangeMax = it.coerceAtLeast(activeMask.rangeMin + 0.05f))) }
                        )
                    }
                    MaskShapeKind.COLOR_RANGE -> {
                        ToolboxSliderRow(
                            label = "Target Hue",
                            value = activeMask.targetHueDeg,
                            valueRange = 0f..360f,
                            valueText = "${activeMask.targetHueDeg.roundToInt()}°",
                            onValueChange = { updateMask(activeMask.copy(targetHueDeg = it)) }
                        )
                        ToolboxSliderRow(
                            label = "Range",
                            value = activeMask.rangeSmooth,
                            valueRange = 5f..100f,
                            valueText = "${activeMask.rangeSmooth.roundToInt()}",
                            onValueChange = { updateMask(activeMask.copy(rangeSmooth = it)) }
                        )
                    }
                    else -> Unit
                }
            }

            AdvCard {
                val adj = activeMask.adjust
                ToolboxSliderRow(
                    label = "Exposure",
                    value = adj.exposure,
                    valueRange = -2.5f..2.5f,
                    valueText = String.format(Locale.US, "%+.2f EV", adj.exposure),
                    onValueChange = { updateMask(activeMask.copy(adjust = adj.copy(exposure = it))) }
                )
                ToolboxSliderRow(
                    label = "Contrast",
                    value = adj.contrast,
                    valueRange = -100f..100f,
                    valueText = "${adj.contrast.roundToInt()}",
                    onValueChange = { updateMask(activeMask.copy(adjust = adj.copy(contrast = it))) }
                )
                ToolboxSliderRow(
                    label = "Highlights",
                    value = adj.highlights,
                    valueRange = -100f..100f,
                    valueText = "${adj.highlights.roundToInt()}",
                    onValueChange = { updateMask(activeMask.copy(adjust = adj.copy(highlights = it))) }
                )
                ToolboxSliderRow(
                    label = "Shadows",
                    value = adj.shadows,
                    valueRange = -100f..100f,
                    valueText = "${adj.shadows.roundToInt()}",
                    onValueChange = { updateMask(activeMask.copy(adjust = adj.copy(shadows = it))) }
                )
                ToolboxSliderRow(
                    label = "Temp",
                    value = adj.tempShift,
                    valueRange = -100f..100f,
                    valueText = "${adj.tempShift.roundToInt()}",
                    onValueChange = { updateMask(activeMask.copy(adjust = adj.copy(tempShift = it))) }
                )
                ToolboxSliderRow(
                    label = "Tint",
                    value = adj.tintShift,
                    valueRange = -100f..100f,
                    valueText = "${adj.tintShift.roundToInt()}",
                    onValueChange = { updateMask(activeMask.copy(adjust = adj.copy(tintShift = it))) }
                )
                ToolboxSliderRow(
                    label = "Saturation",
                    value = adj.saturation,
                    valueRange = -100f..100f,
                    valueText = "${adj.saturation.roundToInt()}",
                    onValueChange = { updateMask(activeMask.copy(adjust = adj.copy(saturation = it))) }
                )
                ToolboxSliderRow(
                    label = "Clarity",
                    value = adj.clarity,
                    valueRange = -100f..100f,
                    valueText = "${adj.clarity.roundToInt()}",
                    onValueChange = { updateMask(activeMask.copy(adjust = adj.copy(clarity = it))) }
                )
                ToolboxSliderRow(
                    label = "Dehaze",
                    value = adj.dehaze,
                    valueRange = -100f..100f,
                    valueText = "${adj.dehaze.roundToInt()}",
                    onValueChange = { updateMask(activeMask.copy(adjust = adj.copy(dehaze = it))) }
                )
            }
        }
    }
}

@Composable
internal fun LensBlurSection(
    settings: EmreDevelopSettings,
    onChange: (EmreDevelopSettings) -> Unit
) {
    val blur = settings.lensBlur
    AdvCard {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = "Lens Blur",
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.SemiBold,
                color = MaterialTheme.colorScheme.onSurface
            )
            Switch(
                checked = blur.enabled,
                onCheckedChange = { onChange(settings.copy(lensBlur = blur.copy(enabled = it))) }
            )
        }

        if (blur.enabled) {
            ToolboxAdaptivePillRow(
                items = LensBlurFocusMode.entries,
                label = { it.label },
                selected = { blur.focusMode == it },
                minItemWidth = 80.dp,
                onClick = { onChange(settings.copy(lensBlur = blur.copy(focusMode = it))) }
            )
            ToolboxSliderRow(
                label = "Blur Amount",
                value = blur.amount,
                valueRange = 0f..100f,
                valueText = "${blur.amount.roundToInt()}",
                onValueChange = { onChange(settings.copy(lensBlur = blur.copy(amount = it))) }
            )
            ToolboxSliderRow(
                label = "Bokeh Boost",
                value = blur.bokehBoost,
                valueRange = 0f..100f,
                valueText = "${blur.bokehBoost.roundToInt()}",
                onValueChange = { onChange(settings.copy(lensBlur = blur.copy(bokehBoost = it))) }
            )
            if (blur.focusMode != LensBlurFocusMode.SUBJECT) {
                if (blur.focusMode == LensBlurFocusMode.RADIAL) {
                    ToolboxSliderRow(
                        label = "Focus X",
                        value = blur.focusX,
                        valueRange = 0f..1f,
                        valueText = "${(blur.focusX * 100f).roundToInt()}%",
                        onValueChange = { onChange(settings.copy(lensBlur = blur.copy(focusX = it))) }
                    )
                }
                ToolboxSliderRow(
                    label = "Focus Y",
                    value = blur.focusY,
                    valueRange = 0f..1f,
                    valueText = "${(blur.focusY * 100f).roundToInt()}%",
                    onValueChange = { onChange(settings.copy(lensBlur = blur.copy(focusY = it))) }
                )
                ToolboxSliderRow(
                    label = "Focus Range",
                    value = blur.focusRadius,
                    valueRange = 0.05f..0.65f,
                    valueText = "${(blur.focusRadius * 100f).roundToInt()}%",
                    onValueChange = { onChange(settings.copy(lensBlur = blur.copy(focusRadius = it))) }
                )
                ToolboxSliderRow(
                    label = "Transition",
                    value = blur.transition,
                    valueRange = 0f..100f,
                    valueText = "${blur.transition.roundToInt()}",
                    onValueChange = { onChange(settings.copy(lensBlur = blur.copy(transition = it))) }
                )
            }
        }
    }
}

@Composable
internal fun OpticsSection(
    settings: EmreDevelopSettings,
    onChange: (EmreDevelopSettings) -> Unit
) {
    val o = settings.optics
    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        AdvCard {
            SectionToggleHeader(
                title = "Optics",
                sectionId = "optics",
                settings = settings,
                onChange = onChange,
                onReset = if (!o.isIdentity) {
                    { onChange(settings.copy(optics = OpticsSettings())) }
                } else null
            )
            ToolboxSliderRow(
                label = "Distortion",
                value = o.distortion,
                valueRange = -100f..100f,
                valueText = "${o.distortion.roundToInt()}",
                onValueChange = { onChange(settings.copy(optics = o.copy(distortion = it))) }
            )
            ToolboxSliderRow(
                label = "Lens Vignette",
                value = o.vignetting,
                valueRange = -100f..100f,
                valueText = "${o.vignetting.roundToInt()}",
                onValueChange = { onChange(settings.copy(optics = o.copy(vignetting = it))) }
            )
            if (kotlin.math.abs(o.vignetting) >= 0.5f) {
                ToolboxSliderRow(
                    label = "Midpoint",
                    value = o.vignetteMidpoint,
                    valueRange = 0f..100f,
                    valueText = "${o.vignetteMidpoint.roundToInt()}",
                    onValueChange = { onChange(settings.copy(optics = o.copy(vignetteMidpoint = it))) }
                )
            }
        }
        AdvCard {
            ToolboxSliderRow(
                label = "CA Red/Cyan",
                value = o.caRed,
                valueRange = -100f..100f,
                valueText = "${o.caRed.roundToInt()}",
                onValueChange = { onChange(settings.copy(optics = o.copy(caRed = it))) }
            )
            ToolboxSliderRow(
                label = "CA Blue/Yellow",
                value = o.caBlue,
                valueRange = -100f..100f,
                valueText = "${o.caBlue.roundToInt()}",
                onValueChange = { onChange(settings.copy(optics = o.copy(caBlue = it))) }
            )
            ToolboxSliderRow(
                label = "Defringe Purple",
                value = o.defringePurple,
                valueRange = 0f..100f,
                valueText = "${o.defringePurple.roundToInt()}",
                onValueChange = { onChange(settings.copy(optics = o.copy(defringePurple = it))) }
            )
            ToolboxSliderRow(
                label = "Defringe Green",
                value = o.defringeGreen,
                valueRange = 0f..100f,
                valueText = "${o.defringeGreen.roundToInt()}",
                onValueChange = { onChange(settings.copy(optics = o.copy(defringeGreen = it))) }
            )
        }
    }
}

@Composable
internal fun GeometrySection(
    settings: EmreDevelopSettings,
    onChange: (EmreDevelopSettings) -> Unit
) {
    val g = settings.geometry
    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        AdvCard {
            SectionToggleHeader(
                title = "Geometry",
                sectionId = "geometry",
                settings = settings,
                onChange = onChange,
                onReset = if (!g.isIdentity) {
                    { onChange(settings.copy(geometry = GeometrySettings())) }
                } else null
            )
            ToolboxSliderRow(
                label = "Vertical",
                value = g.vertical,
                valueRange = -100f..100f,
                valueText = "${g.vertical.roundToInt()}",
                onValueChange = { onChange(settings.copy(geometry = g.copy(vertical = it))) }
            )
            ToolboxSliderRow(
                label = "Horizontal",
                value = g.horizontal,
                valueRange = -100f..100f,
                valueText = "${g.horizontal.roundToInt()}",
                onValueChange = { onChange(settings.copy(geometry = g.copy(horizontal = it))) }
            )
            ToolboxSliderRow(
                label = "Rotate",
                value = g.rotate,
                valueRange = -45f..45f,
                valueText = String.format(Locale.US, "%+.1f°", g.rotate),
                onValueChange = { onChange(settings.copy(geometry = g.copy(rotate = it))) }
            )
            ToolboxSliderRow(
                label = "Aspect",
                value = g.aspect,
                valueRange = -100f..100f,
                valueText = "${g.aspect.roundToInt()}",
                onValueChange = { onChange(settings.copy(geometry = g.copy(aspect = it))) }
            )
        }
        AdvCard {
            ToolboxSliderRow(
                label = "Scale",
                value = g.scale,
                valueRange = 50f..150f,
                valueText = "${g.scale.roundToInt()}%",
                onValueChange = { onChange(settings.copy(geometry = g.copy(scale = it))) }
            )
            ToolboxSliderRow(
                label = "X Offset",
                value = g.offsetX,
                valueRange = -100f..100f,
                valueText = "${g.offsetX.roundToInt()}",
                onValueChange = { onChange(settings.copy(geometry = g.copy(offsetX = it))) }
            )
            ToolboxSliderRow(
                label = "Y Offset",
                value = g.offsetY,
                valueRange = -100f..100f,
                valueText = "${g.offsetY.roundToInt()}",
                onValueChange = { onChange(settings.copy(geometry = g.copy(offsetY = it))) }
            )
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = "Constrain Crop",
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurface
                )
                Switch(
                    checked = g.constrainCrop,
                    onCheckedChange = { onChange(settings.copy(geometry = g.copy(constrainCrop = it))) }
                )
            }
        }
    }
}

@Composable
internal fun RetouchSection(
    settings: EmreDevelopSettings,
    onChange: (EmreDevelopSettings) -> Unit
) {
    var selectedSpotId by remember(settings.spots.size) {
        mutableLongStateOf(settings.spots.lastOrNull()?.id ?: -1L)
    }
    var selectedEyeId by remember(settings.redEyes.size) {
        mutableLongStateOf(settings.redEyes.lastOrNull()?.id ?: -1L)
    }
    val spot = settings.spots.firstOrNull { it.id == selectedSpotId } ?: settings.spots.firstOrNull()
    val eye = settings.redEyes.firstOrNull { it.id == selectedEyeId } ?: settings.redEyes.firstOrNull()

    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        AdvCard {
            SectionToggleHeader(
                title = "Heal & Clone",
                sectionId = "spots",
                settings = settings,
                onChange = onChange,
                onReset = if (settings.spots.isNotEmpty()) {
                    { onChange(settings.copy(spots = emptyList())) }
                } else null
            )
            CenteredScrollablePillRow(
                modifier = Modifier.fillMaxWidth(),
                spacing = 8.dp,
                outlinedRow = true
            ) {
                ToolboxPillChip(
                    label = "+ Heal",
                    selected = false,
                    onClick = {
                        val id = System.nanoTime()
                        val next = SpotRemovalEntry(id = id, kind = SpotRemovalKind.HEAL)
                        selectedSpotId = id
                        onChange(settings.copy(spots = settings.spots + next))
                    }
                )
                ToolboxPillChip(
                    label = "+ Clone",
                    selected = false,
                    onClick = {
                        val id = System.nanoTime()
                        val next = SpotRemovalEntry(id = id, kind = SpotRemovalKind.CLONE)
                        selectedSpotId = id
                        onChange(settings.copy(spots = settings.spots + next))
                    }
                )
                settings.spots.forEachIndexed { idx, s ->
                    ToolboxPillChip(
                        label = "${s.kind.label} #${idx + 1}",
                        selected = spot?.id == s.id,
                        onClick = { selectedSpotId = s.id }
                    )
                }
            }

            if (spot != null) {
                fun updateSpot(next: SpotRemovalEntry) {
                    onChange(settings.copy(spots = settings.spots.map { if (it.id == next.id) next else it }))
                }
                ToolboxSliderRow(
                    label = "Target X",
                    value = spot.x,
                    valueRange = 0f..1f,
                    valueText = "${(spot.x * 100f).roundToInt()}%",
                    onValueChange = { updateSpot(spot.copy(x = it)) }
                )
                ToolboxSliderRow(
                    label = "Target Y",
                    value = spot.y,
                    valueRange = 0f..1f,
                    valueText = "${(spot.y * 100f).roundToInt()}%",
                    onValueChange = { updateSpot(spot.copy(y = it)) }
                )
                ToolboxSliderRow(
                    label = "Source X",
                    value = spot.sourceX,
                    valueRange = 0f..1f,
                    valueText = "${(spot.sourceX * 100f).roundToInt()}%",
                    onValueChange = { updateSpot(spot.copy(sourceX = it)) }
                )
                ToolboxSliderRow(
                    label = "Source Y",
                    value = spot.sourceY,
                    valueRange = 0f..1f,
                    valueText = "${(spot.sourceY * 100f).roundToInt()}%",
                    onValueChange = { updateSpot(spot.copy(sourceY = it)) }
                )
                ToolboxSliderRow(
                    label = "Size",
                    value = spot.radius,
                    valueRange = 0.008f..0.18f,
                    valueText = "${(spot.radius * 100f).roundToInt()}%",
                    onValueChange = { updateSpot(spot.copy(radius = it)) }
                )
                ToolboxSliderRow(
                    label = "Feather",
                    value = spot.feather,
                    valueRange = 5f..100f,
                    valueText = "${spot.feather.roundToInt()}%",
                    onValueChange = { updateSpot(spot.copy(feather = it)) }
                )
                ToolboxSliderRow(
                    label = "Opacity",
                    value = spot.opacity,
                    valueRange = 10f..100f,
                    valueText = "${spot.opacity.roundToInt()}%",
                    onValueChange = { updateSpot(spot.copy(opacity = it)) }
                )
                ToolboxPillChip(
                    label = "Remove Spot",
                    selected = false,
                    onClick = {
                        val rem = settings.spots.filterNot { it.id == spot.id }
                        selectedSpotId = rem.lastOrNull()?.id ?: -1L
                        onChange(settings.copy(spots = rem))
                    }
                )
            }
        }

        AdvCard {
            SectionToggleHeader(
                title = "Red Eye & Pet Eye",
                sectionId = "redEye",
                settings = settings,
                onChange = onChange,
                onReset = if (settings.redEyes.isNotEmpty()) {
                    { onChange(settings.copy(redEyes = emptyList())) }
                } else null
            )
            CenteredScrollablePillRow(
                modifier = Modifier.fillMaxWidth(),
                spacing = 8.dp,
                outlinedRow = true
            ) {
                ToolboxPillChip(
                    label = "+ Red Eye",
                    selected = false,
                    onClick = {
                        val id = System.nanoTime()
                        val next = RedEyeEntry(id = id, petEye = false)
                        selectedEyeId = id
                        onChange(settings.copy(redEyes = settings.redEyes + next))
                    }
                )
                ToolboxPillChip(
                    label = "+ Pet Eye",
                    selected = false,
                    onClick = {
                        val id = System.nanoTime()
                        val next = RedEyeEntry(id = id, petEye = true)
                        selectedEyeId = id
                        onChange(settings.copy(redEyes = settings.redEyes + next))
                    }
                )
                settings.redEyes.forEachIndexed { idx, e ->
                    ToolboxPillChip(
                        label = (if (e.petEye) "Pet" else "Eye") + " #${idx + 1}",
                        selected = eye?.id == e.id,
                        onClick = { selectedEyeId = e.id }
                    )
                }
            }
            if (eye != null) {
                fun updateEye(next: RedEyeEntry) {
                    onChange(settings.copy(redEyes = settings.redEyes.map { if (it.id == next.id) next else it }))
                }
                ToolboxSliderRow(
                    label = "Center X",
                    value = eye.x,
                    valueRange = 0f..1f,
                    valueText = "${(eye.x * 100f).roundToInt()}%",
                    onValueChange = { updateEye(eye.copy(x = it)) }
                )
                ToolboxSliderRow(
                    label = "Center Y",
                    value = eye.y,
                    valueRange = 0f..1f,
                    valueText = "${(eye.y * 100f).roundToInt()}%",
                    onValueChange = { updateEye(eye.copy(y = it)) }
                )
                ToolboxSliderRow(
                    label = "Pupil Size",
                    value = eye.radius,
                    valueRange = 0.008f..0.12f,
                    valueText = "${(eye.radius * 100f).roundToInt()}%",
                    onValueChange = { updateEye(eye.copy(radius = it)) }
                )
                ToolboxSliderRow(
                    label = "Darken",
                    value = eye.darken,
                    valueRange = 0f..100f,
                    valueText = "${eye.darken.roundToInt()}%",
                    onValueChange = { updateEye(eye.copy(darken = it)) }
                )
                ToolboxPillChip(
                    label = "Remove Eye",
                    selected = false,
                    onClick = {
                        val rem = settings.redEyes.filterNot { it.id == eye.id }
                        selectedEyeId = rem.lastOrNull()?.id ?: -1L
                        onChange(settings.copy(redEyes = rem))
                    }
                )
            }
        }
    }
}

@Composable
internal fun CalibrationAndChannelMixerSection(
    settings: EmreDevelopSettings,
    onChange: (EmreDevelopSettings) -> Unit
) {
    val cal = settings.calibration
    val cm = settings.channelMixer
    var activeChannelOut by remember { mutableStateOf("Red") }

    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        AdvCard {
            SectionToggleHeader(
                title = "Calibration",
                sectionId = "calibration",
                settings = settings,
                onChange = onChange,
                onReset = if (!cal.isIdentity) {
                    { onChange(settings.copy(calibration = CameraCalibrationSettings())) }
                } else null
            )
            ToolboxSliderRow(
                label = "Shadow Tint",
                value = cal.shadowTint,
                valueRange = -100f..100f,
                valueText = "${cal.shadowTint.roundToInt()}",
                onValueChange = { onChange(settings.copy(calibration = cal.copy(shadowTint = it))) }
            )
            ToolboxSliderRow(
                label = "Red Primary Hue",
                value = cal.redHue,
                valueRange = -100f..100f,
                valueText = "${cal.redHue.roundToInt()}",
                onValueChange = { onChange(settings.copy(calibration = cal.copy(redHue = it))) }
            )
            ToolboxSliderRow(
                label = "Red Primary Sat",
                value = cal.redSat,
                valueRange = -100f..100f,
                valueText = "${cal.redSat.roundToInt()}",
                onValueChange = { onChange(settings.copy(calibration = cal.copy(redSat = it))) }
            )
            ToolboxSliderRow(
                label = "Green Primary Hue",
                value = cal.greenHue,
                valueRange = -100f..100f,
                valueText = "${cal.greenHue.roundToInt()}",
                onValueChange = { onChange(settings.copy(calibration = cal.copy(greenHue = it))) }
            )
            ToolboxSliderRow(
                label = "Green Primary Sat",
                value = cal.greenSat,
                valueRange = -100f..100f,
                valueText = "${cal.greenSat.roundToInt()}",
                onValueChange = { onChange(settings.copy(calibration = cal.copy(greenSat = it))) }
            )
            ToolboxSliderRow(
                label = "Blue Primary Hue",
                value = cal.blueHue,
                valueRange = -100f..100f,
                valueText = "${cal.blueHue.roundToInt()}",
                onValueChange = { onChange(settings.copy(calibration = cal.copy(blueHue = it))) }
            )
            ToolboxSliderRow(
                label = "Blue Primary Sat",
                value = cal.blueSat,
                valueRange = -100f..100f,
                valueText = "${cal.blueSat.roundToInt()}",
                onValueChange = { onChange(settings.copy(calibration = cal.copy(blueSat = it))) }
            )
        }

        AdvCard {
            SectionToggleHeader(
                title = "RGB Channel Mixer",
                sectionId = "channelMixer",
                settings = settings,
                onChange = onChange,
                onReset = if (!cm.isIdentity) {
                    { onChange(settings.copy(channelMixer = ChannelMixerSettings.IDENTITY)) }
                } else null
            )

            CenteredScrollablePillRow(
                modifier = Modifier.fillMaxWidth(),
                spacing = 8.dp,
                outlinedRow = true
            ) {
                ToolboxPillChip(
                    label = "Infrared R↔B",
                    selected = cm == ChannelMixerSettings.INFRARED_SWAP,
                    onClick = { onChange(settings.copy(channelMixer = ChannelMixerSettings.INFRARED_SWAP)) }
                )
                ToolboxPillChip(
                    label = "Identity",
                    selected = cm.isIdentity,
                    onClick = { onChange(settings.copy(channelMixer = ChannelMixerSettings.IDENTITY)) }
                )
            }

            ToolboxAdaptivePillRow(
                items = listOf("Red", "Green", "Blue"),
                label = { "$it Out" },
                selected = { activeChannelOut == it },
                minItemWidth = 72.dp,
                onClick = { activeChannelOut = it }
            )

            when (activeChannelOut) {
                "Red" -> {
                    ToolboxSliderRow("Red In", cm.rr, -200f..200f, "${cm.rr.roundToInt()}%", { onChange(settings.copy(channelMixer = cm.copy(rr = it))) })
                    ToolboxSliderRow("Green In", cm.rg, -200f..200f, "${cm.rg.roundToInt()}%", { onChange(settings.copy(channelMixer = cm.copy(rg = it))) })
                    ToolboxSliderRow("Blue In", cm.rb, -200f..200f, "${cm.rb.roundToInt()}%", { onChange(settings.copy(channelMixer = cm.copy(rb = it))) })
                }
                "Green" -> {
                    ToolboxSliderRow("Red In", cm.gr, -200f..200f, "${cm.gr.roundToInt()}%", { onChange(settings.copy(channelMixer = cm.copy(gr = it))) })
                    ToolboxSliderRow("Green In", cm.gg, -200f..200f, "${cm.gg.roundToInt()}%", { onChange(settings.copy(channelMixer = cm.copy(gg = it))) })
                    ToolboxSliderRow("Blue In", cm.gb, -200f..200f, "${cm.gb.roundToInt()}%", { onChange(settings.copy(channelMixer = cm.copy(gb = it))) })
                }
                else -> {
                    ToolboxSliderRow("Red In", cm.br, -200f..200f, "${cm.br.roundToInt()}%", { onChange(settings.copy(channelMixer = cm.copy(br = it))) })
                    ToolboxSliderRow("Green In", cm.bg, -200f..200f, "${cm.bg.roundToInt()}%", { onChange(settings.copy(channelMixer = cm.copy(bg = it))) })
                    ToolboxSliderRow("Blue In", cm.bb, -200f..200f, "${cm.bb.roundToInt()}%", { onChange(settings.copy(channelMixer = cm.copy(bb = it))) })
                }
            }
        }
    }
}

@Composable
internal fun NegativeSection(
    settings: EmreDevelopSettings,
    onChange: (EmreDevelopSettings) -> Unit
) {
    val neg = settings.negative
    AdvCard {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = "Film Negative",
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.SemiBold,
                color = MaterialTheme.colorScheme.onSurface
            )
            Switch(
                checked = neg.enabled,
                onCheckedChange = { onChange(settings.copy(negative = neg.copy(enabled = it))) }
            )
        }

        if (neg.enabled) {
            CenteredScrollablePillRow(
                modifier = Modifier.fillMaxWidth(),
                spacing = 8.dp,
                outlinedRow = true
            ) {
                ToolboxPillChip(
                    label = "Color",
                    selected = !neg.isMonochrome,
                    onClick = { onChange(settings.copy(negative = neg.copy(isMonochrome = false))) }
                )
                ToolboxPillChip(
                    label = "B&W",
                    selected = neg.isMonochrome,
                    onClick = { onChange(settings.copy(negative = neg.copy(isMonochrome = true))) }
                )
            }
            ToolboxSliderRow(
                label = "Density Gamma",
                value = neg.densityGamma,
                valueRange = 0.35f..1.40f,
                valueText = String.format(Locale.US, "%.2f", neg.densityGamma),
                onValueChange = { onChange(settings.copy(negative = neg.copy(densityGamma = it))) }
            )
            ToolboxSliderRow(
                label = "Black Point",
                value = neg.blackPoint,
                valueRange = -50f..50f,
                valueText = "${neg.blackPoint.roundToInt()}",
                onValueChange = { onChange(settings.copy(negative = neg.copy(blackPoint = it))) }
            )
            ToolboxSliderRow(
                label = "White Point",
                value = neg.whitePoint,
                valueRange = -50f..50f,
                valueText = "${neg.whitePoint.roundToInt()}",
                onValueChange = { onChange(settings.copy(negative = neg.copy(whitePoint = it))) }
            )
            if (!neg.isMonochrome) {
                ToolboxSliderRow(
                    label = "Warmth",
                    value = neg.warmth,
                    valueRange = -100f..100f,
                    valueText = "${neg.warmth.roundToInt()}",
                    onValueChange = { onChange(settings.copy(negative = neg.copy(warmth = it))) }
                )
                ToolboxSliderRow(
                    label = "Tint",
                    value = neg.tint,
                    valueRange = -100f..100f,
                    valueText = "${neg.tint.roundToInt()}",
                    onValueChange = { onChange(settings.copy(negative = neg.copy(tint = it))) }
                )
            }
        }
    }
}

package com.amresalehin.emre.imagestudio.develop

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.basicMarquee
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.AutoAwesome
import androidx.compose.material.icons.outlined.ContentCopy
import androidx.compose.material.icons.outlined.Restore
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.amresalehin.emre.files.explorer.CenteredScrollablePillRow
import com.amresalehin.emre.imagestudio.StudioAdaptivePillRow
import com.amresalehin.emre.imagestudio.StudioPillChip
import com.amresalehin.emre.imagestudio.StudioSliderRow
import java.util.Locale
import kotlin.math.PI
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sin

internal enum class DevelopSection(val label: String) {
    PRESETS("Presets"),
    LIGHT("Light"),
    COLOR("Color"),
    CURVE("Curve"),
    MIXER("Mixer"),
    POINT_COLOR("Point"),
    GRADING("Grading"),
    EFFECTS("Effects"),
    DETAIL("Detail"),
    MASKS("Masks"),
    LENS_BLUR("Lens Blur"),
    OPTICS("Optics"),
    GEOMETRY("Geometry"),
    RETOUCH("Retouch"),
    CALIBRATE("Calibrate"),
    NEGATIVE("Negative")
}

@Composable
internal fun EmreDevelopControls(
    settings: EmreDevelopSettings,
    histogram: DevelopHistogram?,
    onChange: (EmreDevelopSettings) -> Unit,
    onAutoDevelop: () -> Unit,
    onCopyRecipe: () -> Unit,
    onPasteRecipe: () -> Unit,
    onSelectivePaste: (() -> Unit)? = null,
    hasCopiedRecipe: Boolean,
    onImportLut: () -> Unit = {},
    modifier: Modifier = Modifier
) {
    var activeSection by remember { mutableStateOf(DevelopSection.LIGHT) }
    var presetCategory by remember { mutableStateOf("All") }
    var activeCurveChannel by remember { mutableStateOf(CurveChannel.RGB) }
    var activeMixerBand by remember { mutableStateOf(ColorMixerBand.RED) }
    var activeGradingWheel by remember { mutableStateOf(GradingWheelKind.SHADOWS) }

    Column(
        modifier = modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        if (histogram != null) {
            DevelopHistogramCard(histogram = histogram)
        }

        CenteredScrollablePillRow(
            modifier = Modifier.fillMaxWidth(),
            spacing = 8.dp,
            outlinedRow = true
        ) {
            StudioPillChip(
                label = "Auto",
                selected = false,
                icon = Icons.Outlined.AutoAwesome,
                onClick = onAutoDevelop
            )
            StudioPillChip(
                label = "B&W",
                selected = settings.treatment == DevelopTreatment.BLACK_AND_WHITE,
                onClick = {
                    val next = if (settings.treatment == DevelopTreatment.BLACK_AND_WHITE) {
                        DevelopTreatment.COLOR
                    } else {
                        DevelopTreatment.BLACK_AND_WHITE
                    }
                    onChange(settings.copy(treatment = next))
                }
            )
            StudioPillChip(
                label = "Copy",
                selected = false,
                icon = Icons.Outlined.ContentCopy,
                onClick = onCopyRecipe
            )
            if (hasCopiedRecipe) {
                StudioPillChip(
                    label = "Paste",
                    selected = false,
                    onClick = onPasteRecipe
                )
                if (onSelectivePaste != null) {
                    StudioPillChip(
                        label = "Paste…",
                        selected = false,
                        onClick = onSelectivePaste
                    )
                }
            }
            if (!settings.isIdentity) {
                StudioPillChip(
                    label = "Reset",
                    selected = false,
                    icon = Icons.Outlined.Restore,
                    onClick = { onChange(EmreDevelopSettings()) }
                )
            }
        }

        // Develop Section Selector Pills
        StudioAdaptivePillRow(
            items = DevelopSection.entries,
            label = { it.label },
            selected = { activeSection == it },
            minItemWidth = 74.dp,
            onClick = { activeSection = it }
        )

        when (activeSection) {
            DevelopSection.PRESETS -> {
                PresetsSection(
                    settings = settings,
                    selectedCategory = presetCategory,
                    onSelectCategory = { presetCategory = it },
                    onChange = onChange,
                    onImportLut = onImportLut
                )
            }

            DevelopSection.LIGHT -> {
                LightSection(settings = settings, onChange = onChange)
            }

            DevelopSection.COLOR -> {
                ColorSection(settings = settings, onChange = onChange)
            }

            DevelopSection.CURVE -> {
                ToneCurveSection(
                    settings = settings,
                    activeChannel = activeCurveChannel,
                    onSelectChannel = { activeCurveChannel = it },
                    onChange = onChange
                )
            }

            DevelopSection.MIXER -> {
                ColorMixerSection(
                    settings = settings,
                    activeBand = activeMixerBand,
                    onSelectBand = { activeMixerBand = it },
                    onChange = onChange
                )
            }

            DevelopSection.GRADING -> {
                ColorGradingSection(
                    settings = settings,
                    activeWheel = activeGradingWheel,
                    onSelectWheel = { activeGradingWheel = it },
                    onChange = onChange
                )
            }

            DevelopSection.EFFECTS -> {
                EffectsSection(settings = settings, onChange = onChange)
            }

            DevelopSection.POINT_COLOR -> {
                PointColorSection(settings = settings, onChange = onChange)
            }

            DevelopSection.DETAIL -> {
                DetailSection(settings = settings, onChange = onChange)
            }

            DevelopSection.MASKS -> {
                MasksSection(settings = settings, onChange = onChange)
            }

            DevelopSection.LENS_BLUR -> {
                LensBlurSection(settings = settings, onChange = onChange)
            }

            DevelopSection.OPTICS -> {
                OpticsSection(settings = settings, onChange = onChange)
            }

            DevelopSection.GEOMETRY -> {
                GeometrySection(settings = settings, onChange = onChange)
            }

            DevelopSection.RETOUCH -> {
                RetouchSection(settings = settings, onChange = onChange)
            }

            DevelopSection.CALIBRATE -> {
                CalibrationAndChannelMixerSection(settings = settings, onChange = onChange)
            }

            DevelopSection.NEGATIVE -> {
                NegativeSection(settings = settings, onChange = onChange)
            }
        }
    }
}

@Composable
private fun DevelopSectionCard(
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
private fun DevelopHistogramCard(
    histogram: DevelopHistogram,
    modifier: Modifier = Modifier
) {
    val lumaColor = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.24f)
    val lumaStroke = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.65f)
    val clipDotColor = MaterialTheme.colorScheme.onSurface

    Surface(
        shape = RoundedCornerShape(18.dp),
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f)),
        modifier = modifier
            .fillMaxWidth()
            .height(60.dp)
    ) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(horizontal = 12.dp, vertical = 8.dp)
        ) {
            Canvas(modifier = Modifier.fillMaxSize()) {
                val w = size.width
                val h = size.height
                if (w <= 2f || h <= 2f) return@Canvas
                val maxV = histogram.maxBin.coerceAtLeast(1).toFloat()

                fun drawChannel(bins: IntArray, fillColor: Color, strokeColor: Color? = null) {
                    val path = Path().apply {
                        moveTo(0f, h)
                        for (i in 0 until 256 step 2) {
                            val x = (i / 255f) * w
                            val norm = (bins[i].toFloat() / maxV).coerceIn(0f, 1f)
                            lineTo(x, h - norm * h)
                        }
                        lineTo(w, h)
                        close()
                    }
                    drawPath(path, color = fillColor)
                    if (strokeColor != null) {
                        drawPath(path, color = strokeColor, style = Stroke(width = 1.dp.toPx()))
                    }
                }

                drawChannel(histogram.red, Color(0x44E53935))
                drawChannel(histogram.green, Color(0x4443A047))
                drawChannel(histogram.blue, Color(0x441E88E5))
                drawChannel(histogram.luma, lumaColor, lumaStroke)
            }

            if (histogram.shadowClipped) {
                Box(
                    modifier = Modifier
                        .align(Alignment.TopStart)
                        .size(6.dp)
                        .clip(CircleShape)
                        .background(clipDotColor)
                )
            }
            if (histogram.highlightClipped) {
                Box(
                    modifier = Modifier
                        .align(Alignment.TopEnd)
                        .size(6.dp)
                        .clip(CircleShape)
                        .background(clipDotColor)
                )
            }
        }
    }
}

@Composable
private fun PresetsSection(
    settings: EmreDevelopSettings,
    selectedCategory: String,
    onSelectCategory: (String) -> Unit,
    onChange: (EmreDevelopSettings) -> Unit,
    onImportLut: () -> Unit = {}
) {
    val categories = remember { listOf("All", "Color", "Film", "Creative", "B&W") }
    val filtered = remember(selectedCategory) {
        if (selectedCategory == "All") {
            EmreDevelopPresets.ALL
        } else {
            EmreDevelopPresets.ALL.filter { it.category == selectedCategory }
        }
    }
    val activePreset = remember(settings.activePresetId) {
        EmreDevelopPresets.ALL.firstOrNull { it.id == settings.activePresetId }
    }

    DevelopSectionCard {
        StudioAdaptivePillRow(
            items = categories,
            label = { it },
            selected = { selectedCategory == it },
            minItemWidth = 64.dp,
            onClick = onSelectCategory
        )

        CenteredScrollablePillRow(
            modifier = Modifier.fillMaxWidth(),
            spacing = 8.dp,
            outlinedRow = true
        ) {
            StudioPillChip(
                label = "Original",
                selected = settings.activePresetId == null && settings.isIdentity,
                onClick = { onChange(EmreDevelopSettings()) }
            )
            filtered.forEach { preset ->
                StudioPillChip(
                    label = preset.name,
                    selected = settings.activePresetId == preset.id,
                    onClick = {
                        onChange(EmreDevelopPresets.applyScaled(preset, 100f))
                    }
                )
            }
        }

        if (activePreset != null) {
            StudioSliderRow(
                label = "Amount",
                value = settings.presetAmount,
                valueRange = 0f..200f,
                valueText = "${settings.presetAmount.roundToInt()}%",
                onValueChange = { amt ->
                    onChange(EmreDevelopPresets.applyScaled(activePreset, amt))
                }
            )
        }
    }

    DevelopSectionCard {
        val hasLut = !settings.lut.uri.isNullOrBlank()
        val lutEnabled = settings.sectionEnabled("lut")
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = "Custom LUT",
                    style = MaterialTheme.typography.labelLarge,
                    fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.onSurface
                )
                Text(
                    text = if (hasLut) {
                        settings.lut.name.ifBlank { "Loaded LUT" }
                    } else {
                        "Import .cube or .3dl 3D LUT"
                    },
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
            Spacer(Modifier.width(8.dp))
            StudioPillChip(
                label = if (hasLut) "Change" else "Import LUT",
                selected = hasLut && lutEnabled,
                onClick = onImportLut
            )
        }

        if (hasLut) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                StudioPillChip(
                    label = if (lutEnabled) "Enabled" else "Bypassed",
                    selected = lutEnabled,
                    onClick = { onChange(settings.withSectionToggled("lut")) }
                )
                StudioPillChip(
                    label = "Clear",
                    selected = false,
                    onClick = { onChange(settings.copy(lut = DevelopLutSettings())) }
                )
            }
            StudioSliderRow(
                label = "LUT Intensity",
                value = settings.lut.intensity,
                valueRange = 0f..100f,
                valueText = "${settings.lut.intensity.roundToInt()}%",
                onValueChange = { pct ->
                    onChange(settings.copy(lut = settings.lut.copy(intensity = pct)))
                }
            )
        }
    }
}

@Composable
private fun LightSection(
    settings: EmreDevelopSettings,
    onChange: (EmreDevelopSettings) -> Unit
) {
    val light = settings.light
    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        DevelopSectionCard {
            StudioSliderRow(
                label = "Exposure",
                value = light.exposure,
                valueRange = -3.0f..3.0f,
                valueText = String.format(Locale.US, "%+.2f EV", light.exposure),
                onValueChange = { onChange(settings.copy(light = light.copy(exposure = it))) }
            )
            StudioSliderRow(
                label = "Contrast",
                value = light.contrast,
                valueRange = -100f..100f,
                valueText = "${light.contrast.roundToInt()}",
                onValueChange = { onChange(settings.copy(light = light.copy(contrast = it))) }
            )
        }
        DevelopSectionCard {
            StudioSliderRow(
                label = "Highlights",
                value = light.highlights,
                valueRange = -100f..100f,
                valueText = "${light.highlights.roundToInt()}",
                onValueChange = { onChange(settings.copy(light = light.copy(highlights = it))) }
            )
            StudioSliderRow(
                label = "Shadows",
                value = light.shadows,
                valueRange = -100f..100f,
                valueText = "${light.shadows.roundToInt()}",
                onValueChange = { onChange(settings.copy(light = light.copy(shadows = it))) }
            )
            StudioSliderRow(
                label = "Whites",
                value = light.whites,
                valueRange = -100f..100f,
                valueText = "${light.whites.roundToInt()}",
                onValueChange = { onChange(settings.copy(light = light.copy(whites = it))) }
            )
            StudioSliderRow(
                label = "Blacks",
                value = light.blacks,
                valueRange = -100f..100f,
                valueText = "${light.blacks.roundToInt()}",
                onValueChange = { onChange(settings.copy(light = light.copy(blacks = it))) }
            )
        }
    }
}

@Composable
private fun ColorSection(
    settings: EmreDevelopSettings,
    onChange: (EmreDevelopSettings) -> Unit
) {
    val wb = settings.wb
    val color = settings.color
    val wbPresets = remember {
        listOf(
            WhiteBalancePreset.AS_SHOT,
            WhiteBalancePreset.DAYLIGHT,
            WhiteBalancePreset.CLOUDY,
            WhiteBalancePreset.SHADE,
            WhiteBalancePreset.TUNGSTEN,
            WhiteBalancePreset.FLUORESCENT,
            WhiteBalancePreset.FLASH
        )
    }

    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        DevelopSectionCard {
            StudioAdaptivePillRow(
                items = wbPresets,
                label = { it.label },
                selected = { wb.preset == it },
                minItemWidth = 76.dp,
                onClick = { preset ->
                    val nextWb = if (preset == WhiteBalancePreset.AS_SHOT) {
                        WhiteBalanceSettings()
                    } else {
                        WhiteBalanceSettings(
                            preset = preset,
                            tempK = preset.tempK ?: wb.tempK,
                            tint = preset.tint ?: wb.tint
                        )
                    }
                    onChange(settings.copy(wb = nextWb))
                }
            )
            StudioSliderRow(
                label = "Temp",
                value = wb.tempK,
                valueRange = 2000f..12000f,
                valueText = "${wb.tempK.roundToInt()} K",
                onValueChange = {
                    onChange(settings.copy(wb = wb.copy(preset = WhiteBalancePreset.CUSTOM, tempK = it)))
                }
            )
            StudioSliderRow(
                label = "Tint",
                value = wb.tint,
                valueRange = -100f..100f,
                valueText = "${wb.tint.roundToInt()}",
                onValueChange = {
                    onChange(settings.copy(wb = wb.copy(preset = WhiteBalancePreset.CUSTOM, tint = it)))
                }
            )
        }
        DevelopSectionCard {
            StudioSliderRow(
                label = "Vibrance",
                value = color.vibrance,
                valueRange = -100f..100f,
                valueText = "${color.vibrance.roundToInt()}",
                onValueChange = { onChange(settings.copy(color = color.copy(vibrance = it))) }
            )
            StudioSliderRow(
                label = "Saturation",
                value = color.saturation,
                valueRange = -100f..100f,
                valueText = "${color.saturation.roundToInt()}",
                onValueChange = { onChange(settings.copy(color = color.copy(saturation = it))) }
            )
        }
    }
}

@Composable
private fun ToneCurveSection(
    settings: EmreDevelopSettings,
    activeChannel: CurveChannel,
    onSelectChannel: (CurveChannel) -> Unit,
    onChange: (EmreDevelopSettings) -> Unit
) {
    val curve = settings.curve
    val points = curve.pointsFor(activeChannel)

    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        DevelopSectionCard {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                StudioAdaptivePillRow(
                    items = CurveChannel.entries,
                    label = { it.label },
                    selected = { activeChannel == it },
                    minItemWidth = 60.dp,
                    onClick = onSelectChannel,
                    modifier = Modifier.weight(1f)
                )
                if (!ToneCurveSettings.isIdentityPoints(points)) {
                    Spacer(Modifier.size(8.dp))
                    StudioPillChip(
                        label = "Reset",
                        selected = false,
                        onClick = {
                            onChange(settings.copy(curve = curve.withPoints(activeChannel, ToneCurveSettings.DEFAULT_POINTS)))
                        }
                    )
                }
            }

            InteractiveToneCurveCanvas(
                channel = activeChannel,
                points = points,
                onPointsChange = { nextPts ->
                    onChange(settings.copy(curve = curve.withPoints(activeChannel, nextPts)))
                }
            )
        }

        DevelopSectionCard {
            StudioSliderRow(
                label = "Highlights",
                value = curve.parametricHighlights,
                valueRange = -100f..100f,
                valueText = "${curve.parametricHighlights.roundToInt()}",
                onValueChange = { onChange(settings.copy(curve = curve.copy(parametricHighlights = it))) }
            )
            StudioSliderRow(
                label = "Lights",
                value = curve.parametricLights,
                valueRange = -100f..100f,
                valueText = "${curve.parametricLights.roundToInt()}",
                onValueChange = { onChange(settings.copy(curve = curve.copy(parametricLights = it))) }
            )
            StudioSliderRow(
                label = "Darks",
                value = curve.parametricDarks,
                valueRange = -100f..100f,
                valueText = "${curve.parametricDarks.roundToInt()}",
                onValueChange = { onChange(settings.copy(curve = curve.copy(parametricDarks = it))) }
            )
            StudioSliderRow(
                label = "Shadows",
                value = curve.parametricShadows,
                valueRange = -100f..100f,
                valueText = "${curve.parametricShadows.roundToInt()}",
                onValueChange = { onChange(settings.copy(curve = curve.copy(parametricShadows = it))) }
            )
        }
    }
}

@Composable
private fun InteractiveToneCurveCanvas(
    channel: CurveChannel,
    points: List<CurvePoint>,
    onPointsChange: (List<CurvePoint>) -> Unit
) {
    val lineColor = when (channel) {
        CurveChannel.RGB -> MaterialTheme.colorScheme.onSurface
        CurveChannel.RED -> Color(0xFFE53935)
        CurveChannel.GREEN -> Color(0xFF43A047)
        CurveChannel.BLUE -> Color(0xFF1E88E5)
    }
    val gridColor = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.55f)
    val bgColor = MaterialTheme.colorScheme.surfaceContainerHighest.copy(alpha = 0.45f)
    var draggingIndex by remember(channel) { mutableIntStateOf(-1) }

    val splineLut = remember(points) {
        EmreColorScience.MonotoneCurve(points.map { it.x to it.y }).toLut(128)
    }

    Box(
        modifier = Modifier
            .fillMaxWidth()
            .height(168.dp)
            .clip(RoundedCornerShape(14.dp))
            .background(bgColor)
            .pointerInput(points, channel) {
                detectTapGestures(
                    onDoubleTap = {
                        onPointsChange(ToneCurveSettings.DEFAULT_POINTS)
                    },
                    onTap = { pos ->
                        val nx = (pos.x / size.width.coerceAtLeast(1)).coerceIn(0.02f, 0.98f)
                        val ny = (1f - pos.y / size.height.coerceAtLeast(1)).coerceIn(0f, 1f)
                        val existingIdx = points.indexOfFirst { hypot(it.x - nx, it.y - ny) < 0.08f }
                        if (existingIdx >= 0 && existingIdx != 0 && existingIdx != points.lastIndex) {
                            onPointsChange(points.filterIndexed { i, _ -> i != existingIdx })
                        } else if (existingIdx < 0 && points.size < 7) {
                            val next = (points + CurvePoint(nx, ny)).sortedBy { it.x }
                            onPointsChange(next)
                        }
                    }
                )
            }
            .pointerInput(points, channel) {
                detectDragGestures(
                    onDragStart = { pos ->
                        val nx = (pos.x / size.width.coerceAtLeast(1)).coerceIn(0f, 1f)
                        val ny = (1f - pos.y / size.height.coerceAtLeast(1)).coerceIn(0f, 1f)
                        val nearest = points.indices.minByOrNull { i ->
                            hypot(points[i].x - nx, points[i].y - ny)
                        } ?: -1
                        if (nearest >= 0 && hypot(points[nearest].x - nx, points[nearest].y - ny) < 0.14f) {
                            draggingIndex = nearest
                        } else if (points.size < 7) {
                            val added = (points + CurvePoint(nx.coerceIn(0.03f, 0.97f), ny)).sortedBy { it.x }
                            draggingIndex = added.indexOfFirst { it.y == ny && kotlin.math.abs(it.x - nx) < 0.04f }
                            onPointsChange(added)
                        } else {
                            draggingIndex = nearest
                        }
                    },
                    onDragEnd = { draggingIndex = -1 },
                    onDragCancel = { draggingIndex = -1 },
                    onDrag = { change, _ ->
                        change.consume()
                        val idx = draggingIndex
                        if (idx !in points.indices) return@detectDragGestures
                        val nx = (change.position.x / size.width.coerceAtLeast(1)).coerceIn(0f, 1f)
                        val ny = (1f - change.position.y / size.height.coerceAtLeast(1)).coerceIn(0f, 1f)
                        val mutable = points.toMutableList()
                        val clampedX = when (idx) {
                            0 -> 0f
                            mutable.lastIndex -> 1f
                            else -> nx.coerceIn(mutable[idx - 1].x + 0.03f, mutable[idx + 1].x - 0.03f)
                        }
                        mutable[idx] = CurvePoint(clampedX, ny)
                        onPointsChange(mutable)
                    }
                )
            }
    ) {
        Canvas(modifier = Modifier.fillMaxSize()) {
            val w = size.width
            val h = size.height
            // 4x4 grid + diagonal identity reference
            for (i in 1..3) {
                val x = w * i / 4f
                val y = h * i / 4f
                drawLine(gridColor, Offset(x, 0f), Offset(x, h), strokeWidth = 1.dp.toPx())
                drawLine(gridColor, Offset(0f, y), Offset(w, y), strokeWidth = 1.dp.toPx())
            }
            drawLine(gridColor, Offset(0f, h), Offset(w, 0f), strokeWidth = 1.dp.toPx())

            // Monotone spline curve
            val path = Path().apply {
                for (i in splineLut.indices) {
                    val x = (i.toFloat() / (splineLut.size - 1)) * w
                    val y = (1f - splineLut[i]) * h
                    if (i == 0) moveTo(x, y) else lineTo(x, y)
                }
            }
            drawPath(path, color = lineColor, style = Stroke(width = 2.2.dp.toPx(), cap = StrokeCap.Round))

            // Control points
            points.forEach { pt ->
                val center = Offset(pt.x * w, (1f - pt.y) * h)
                drawCircle(color = lineColor, radius = 5.5.dp.toPx(), center = center)
                drawCircle(color = Color.White, radius = 2.5.dp.toPx(), center = center)
            }
        }
    }
}

@Composable
private fun ColorMixerSection(
    settings: EmreDevelopSettings,
    activeBand: ColorMixerBand,
    onSelectBand: (ColorMixerBand) -> Unit,
    onChange: (EmreDevelopSettings) -> Unit
) {
    val mixer = settings.mixer
    val isBw = settings.treatment == DevelopTreatment.BLACK_AND_WHITE

    DevelopSectionCard {
        if (isBw) {
            ColorMixerBand.entries.forEach { band ->
                val v = mixer.bwWeight(band)
                StudioSliderRow(
                    label = band.label,
                    value = v,
                    valueRange = -100f..100f,
                    valueText = "${v.roundToInt()}",
                    onValueChange = { next ->
                        onChange(settings.copy(mixer = mixer.withBwWeight(band, next)))
                    }
                )
            }
        } else {
            CenteredScrollablePillRow(
                modifier = Modifier.fillMaxWidth(),
                spacing = 8.dp,
                outlinedRow = true
            ) {
                ColorMixerBand.entries.forEach { band ->
                    val selected = activeBand == band
                    val bg = if (selected) {
                        MaterialTheme.colorScheme.inverseSurface
                    } else {
                        MaterialTheme.colorScheme.surfaceContainerHigh
                    }
                    val fg = if (selected) {
                        MaterialTheme.colorScheme.inverseOnSurface
                    } else {
                        MaterialTheme.colorScheme.onSurface
                    }
                    Surface(
                        shape = CircleShape,
                        color = bg,
                        contentColor = fg,
                        modifier = Modifier
                            .clip(CircleShape)
                            .clickable { onSelectBand(band) }
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(10.dp)
                                    .clip(CircleShape)
                                    .background(Color(band.swatchArgb))
                            )
                            Text(
                                text = band.label,
                                style = MaterialTheme.typography.labelMedium,
                                fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
                                maxLines = 1,
                                softWrap = false,
                                modifier = Modifier.basicMarquee(iterations = Int.MAX_VALUE)
                            )
                        }
                    }
                }
            }

            val adj = mixer.band(activeBand)
            StudioSliderRow(
                label = "${activeBand.label} Hue",
                value = adj.hue,
                valueRange = -100f..100f,
                valueText = "${adj.hue.roundToInt()}",
                onValueChange = { onChange(settings.copy(mixer = mixer.withBand(activeBand, adj.copy(hue = it)))) }
            )
            StudioSliderRow(
                label = "${activeBand.label} Saturation",
                value = adj.saturation,
                valueRange = -100f..100f,
                valueText = "${adj.saturation.roundToInt()}",
                onValueChange = { onChange(settings.copy(mixer = mixer.withBand(activeBand, adj.copy(saturation = it)))) }
            )
            StudioSliderRow(
                label = "${activeBand.label} Luminance",
                value = adj.luminance,
                valueRange = -100f..100f,
                valueText = "${adj.luminance.roundToInt()}",
                onValueChange = { onChange(settings.copy(mixer = mixer.withBand(activeBand, adj.copy(luminance = it)))) }
            )
        }
    }
}

@Composable
private fun ColorGradingSection(
    settings: EmreDevelopSettings,
    activeWheel: GradingWheelKind,
    onSelectWheel: (GradingWheelKind) -> Unit,
    onChange: (EmreDevelopSettings) -> Unit
) {
    val grading = settings.grading
    val wheel = grading.wheel(activeWheel)

    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        DevelopSectionCard {
            StudioAdaptivePillRow(
                items = GradingWheelKind.entries,
                label = { it.label },
                selected = { activeWheel == it },
                minItemWidth = 72.dp,
                onClick = onSelectWheel
            )

            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(14.dp)
            ) {
                InteractiveColorWheel(
                    wheel = wheel,
                    onChange = { nextWheel ->
                        onChange(settings.copy(grading = grading.withWheel(activeWheel, nextWheel)))
                    },
                    modifier = Modifier
                        .size(132.dp)
                        .aspectRatio(1f)
                )

                Column(
                    modifier = Modifier.weight(1f),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    StudioSliderRow(
                        label = "Hue",
                        value = wheel.hue,
                        valueRange = 0f..360f,
                        valueText = "${wheel.hue.roundToInt()}°",
                        onValueChange = {
                            onChange(settings.copy(grading = grading.withWheel(activeWheel, wheel.copy(hue = it))))
                        }
                    )
                    StudioSliderRow(
                        label = "Saturation",
                        value = wheel.saturation,
                        valueRange = 0f..100f,
                        valueText = "${wheel.saturation.roundToInt()}",
                        onValueChange = {
                            onChange(settings.copy(grading = grading.withWheel(activeWheel, wheel.copy(saturation = it))))
                        }
                    )
                }
            }

            StudioSliderRow(
                label = "Luminance",
                value = wheel.luminance,
                valueRange = -100f..100f,
                valueText = "${wheel.luminance.roundToInt()}",
                onValueChange = {
                    onChange(settings.copy(grading = grading.withWheel(activeWheel, wheel.copy(luminance = it))))
                }
            )
        }

        DevelopSectionCard {
            StudioSliderRow(
                label = "Blending",
                value = grading.blending,
                valueRange = 0f..100f,
                valueText = "${grading.blending.roundToInt()}",
                onValueChange = { onChange(settings.copy(grading = grading.copy(blending = it))) }
            )
            StudioSliderRow(
                label = "Balance",
                value = grading.balance,
                valueRange = -100f..100f,
                valueText = "${grading.balance.roundToInt()}",
                onValueChange = { onChange(settings.copy(grading = grading.copy(balance = it))) }
            )
        }
    }
}

@Composable
private fun InteractiveColorWheel(
    wheel: GradingWheel,
    onChange: (GradingWheel) -> Unit,
    modifier: Modifier = Modifier
) {
    val ringColors = remember {
        listOf(
            Color(0xFFE53935),
            Color(0xFFFB8C00),
            Color(0xFFFDD835),
            Color(0xFF43A047),
            Color(0xFF00ACC1),
            Color(0xFF1E88E5),
            Color(0xFF8E24AA),
            Color(0xFFE53935)
        )
    }
    val surfaceNeutral = MaterialTheme.colorScheme.surfaceContainerHighest
    val borderColor = MaterialTheme.colorScheme.outlineVariant

    fun updateFromPoint(px: Float, py: Float, width: Int, height: Int) {
        val cx = width * 0.5f
        val cy = height * 0.5f
        val radius = min(cx, cy).coerceAtLeast(1f)
        val dx = px - cx
        val dy = py - cy
        val dist = (hypot(dx, dy) / radius).coerceIn(0f, 1f)
        val deg = ((atan2(dy, dx) * 180.0 / PI).toFloat() + 360f) % 360f
        onChange(wheel.copy(hue = deg, saturation = dist * 100f))
    }

    Box(
        modifier = modifier
            .clip(CircleShape)
            .pointerInput(wheel) {
                detectTapGestures(
                    onDoubleTap = { onChange(wheel.copy(hue = 0f, saturation = 0f)) },
                    onTap = { pos -> updateFromPoint(pos.x, pos.y, size.width, size.height) }
                )
            }
            .pointerInput(wheel) {
                detectDragGestures { change, _ ->
                    change.consume()
                    updateFromPoint(change.position.x, change.position.y, size.width, size.height)
                }
            }
    ) {
        Canvas(modifier = Modifier.fillMaxSize()) {
            val radius = min(size.width, size.height) * 0.5f
            val center = Offset(size.width * 0.5f, size.height * 0.5f)
            drawCircle(brush = Brush.sweepGradient(ringColors, center), radius = radius, center = center)
            drawCircle(
                brush = Brush.radialGradient(
                    colors = listOf(surfaceNeutral, Color.Transparent),
                    center = center,
                    radius = radius
                ),
                radius = radius,
                center = center
            )
            drawCircle(
                color = borderColor,
                radius = radius - 1.dp.toPx(),
                center = center,
                style = Stroke(width = 1.dp.toPx())
            )
            // Center crosshair
            drawCircle(color = borderColor, radius = 2.dp.toPx(), center = center)

            // Active thumb
            val rad = Math.toRadians(wheel.hue.toDouble())
            val satR = (wheel.saturation / 100f).coerceIn(0f, 1f) * (radius - 6.dp.toPx())
            val thumb = Offset(
                center.x + (cos(rad) * satR).toFloat(),
                center.y + (sin(rad) * satR).toFloat()
            )
            drawLine(color = Color.White.copy(alpha = 0.7f), start = center, end = thumb, strokeWidth = 1.5.dp.toPx())
            drawCircle(color = Color.Black, radius = 6.5.dp.toPx(), center = thumb)
            drawCircle(color = Color.White, radius = 4.5.dp.toPx(), center = thumb)
        }
    }
}

@Composable
private fun EffectsSection(
    settings: EmreDevelopSettings,
    onChange: (EmreDevelopSettings) -> Unit
) {
    val effects = settings.effects
    val vignette = settings.vignette
    val grain = settings.grain

    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        DevelopSectionCard {
            StudioSliderRow(
                label = "Texture",
                value = effects.texture,
                valueRange = -100f..100f,
                valueText = "${effects.texture.roundToInt()}",
                onValueChange = { onChange(settings.copy(effects = effects.copy(texture = it))) }
            )
            StudioSliderRow(
                label = "Clarity",
                value = effects.clarity,
                valueRange = -100f..100f,
                valueText = "${effects.clarity.roundToInt()}",
                onValueChange = { onChange(settings.copy(effects = effects.copy(clarity = it))) }
            )
            StudioSliderRow(
                label = "Dehaze",
                value = effects.dehaze,
                valueRange = -100f..100f,
                valueText = "${effects.dehaze.roundToInt()}",
                onValueChange = { onChange(settings.copy(effects = effects.copy(dehaze = it))) }
            )
        }

        DevelopSectionCard {
            StudioSliderRow(
                label = "Vignette",
                value = vignette.amount,
                valueRange = -100f..100f,
                valueText = "${vignette.amount.roundToInt()}",
                onValueChange = { onChange(settings.copy(vignette = vignette.copy(amount = it))) }
            )
            if (!vignette.isIdentity) {
                StudioAdaptivePillRow(
                    items = VignetteStyle.entries,
                    label = { it.label },
                    selected = { vignette.style == it },
                    minItemWidth = 76.dp,
                    onClick = { onChange(settings.copy(vignette = vignette.copy(style = it))) }
                )
                StudioSliderRow(
                    label = "Midpoint",
                    value = vignette.midpoint,
                    valueRange = 0f..100f,
                    valueText = "${vignette.midpoint.roundToInt()}",
                    onValueChange = { onChange(settings.copy(vignette = vignette.copy(midpoint = it))) }
                )
                StudioSliderRow(
                    label = "Roundness",
                    value = vignette.roundness,
                    valueRange = -100f..100f,
                    valueText = "${vignette.roundness.roundToInt()}",
                    onValueChange = { onChange(settings.copy(vignette = vignette.copy(roundness = it))) }
                )
                StudioSliderRow(
                    label = "Feather",
                    value = vignette.feather,
                    valueRange = 0f..100f,
                    valueText = "${vignette.feather.roundToInt()}",
                    onValueChange = { onChange(settings.copy(vignette = vignette.copy(feather = it))) }
                )
                StudioSliderRow(
                    label = "Highlights",
                    value = vignette.highlights,
                    valueRange = 0f..100f,
                    valueText = "${vignette.highlights.roundToInt()}",
                    onValueChange = { onChange(settings.copy(vignette = vignette.copy(highlights = it))) }
                )
            }
        }

        DevelopSectionCard {
            StudioSliderRow(
                label = "Grain",
                value = grain.amount,
                valueRange = 0f..100f,
                valueText = "${grain.amount.roundToInt()}",
                onValueChange = { onChange(settings.copy(grain = grain.copy(amount = it))) }
            )
            if (!grain.isIdentity) {
                StudioSliderRow(
                    label = "Size",
                    value = grain.size,
                    valueRange = 0f..100f,
                    valueText = "${grain.size.roundToInt()}",
                    onValueChange = { onChange(settings.copy(grain = grain.copy(size = it))) }
                )
                StudioSliderRow(
                    label = "Roughness",
                    value = grain.roughness,
                    valueRange = 0f..100f,
                    valueText = "${grain.roughness.roundToInt()}",
                    onValueChange = { onChange(settings.copy(grain = grain.copy(roughness = it))) }
                )
            }
        }
    }
}

@Composable
private fun DetailSection(
    settings: EmreDevelopSettings,
    onChange: (EmreDevelopSettings) -> Unit
) {
    val detail = settings.detail
    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        DevelopSectionCard {
            StudioSliderRow(
                label = "Sharpen",
                value = detail.sharpenAmount,
                valueRange = 0f..150f,
                valueText = "${detail.sharpenAmount.roundToInt()}",
                onValueChange = { onChange(settings.copy(detail = detail.copy(sharpenAmount = it))) }
            )
            if (detail.sharpenAmount >= 0.5f) {
                StudioSliderRow(
                    label = "Radius",
                    value = detail.sharpenRadius,
                    valueRange = 0.5f..3.0f,
                    valueText = String.format(Locale.US, "%.1f", detail.sharpenRadius),
                    onValueChange = { onChange(settings.copy(detail = detail.copy(sharpenRadius = it))) }
                )
                StudioSliderRow(
                    label = "Detail",
                    value = detail.sharpenDetail,
                    valueRange = 0f..100f,
                    valueText = "${detail.sharpenDetail.roundToInt()}",
                    onValueChange = { onChange(settings.copy(detail = detail.copy(sharpenDetail = it))) }
                )
                StudioSliderRow(
                    label = "Masking",
                    value = detail.sharpenMasking,
                    valueRange = 0f..100f,
                    valueText = "${detail.sharpenMasking.roundToInt()}",
                    onValueChange = { onChange(settings.copy(detail = detail.copy(sharpenMasking = it))) }
                )
            }
        }
        DevelopSectionCard {
            StudioSliderRow(
                label = "Luminance NR",
                value = detail.luminanceNr,
                valueRange = 0f..100f,
                valueText = "${detail.luminanceNr.roundToInt()}",
                onValueChange = { onChange(settings.copy(detail = detail.copy(luminanceNr = it))) }
            )
            StudioSliderRow(
                label = "Color NR",
                value = detail.colorNr,
                valueRange = 0f..100f,
                valueText = "${detail.colorNr.roundToInt()}",
                onValueChange = { onChange(settings.copy(detail = detail.copy(colorNr = it))) }
            )
        }
    }
}

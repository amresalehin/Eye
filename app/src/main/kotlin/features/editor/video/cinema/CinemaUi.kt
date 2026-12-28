package com.amresalehin.emre.video.cinema

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.AutoAwesome
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.ContentCopy
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.outlined.Restore
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.amresalehin.emre.files.explorer.CenteredScrollablePillRow
import com.amresalehin.emre.imagestudio.StudioAdaptivePillRow
import com.amresalehin.emre.imagestudio.StudioPillChip
import com.amresalehin.emre.imagestudio.StudioSliderRow
import kotlin.math.abs
import kotlin.math.min

/**
 * Minimalist monochrome Compose UI for Emre Cinema (FilmCraft video engine).
 * Follows Emre's design system: borderless CircleShape pills, 18.dp surfaceContainerLow
 * cards, Icons.Outlined.*, and zero explanatory clutter.
 */

private enum class CinemaGradeSubTab(val label: String) {
    PRESETS("Presets"),
    LOG_LUT("Log / LUT"),
    BASIC("Basic"),
    WHEELS("Wheels"),
    CURVES("Curves"),
    VFX("Cinema FX"),
    SCOPES("Scopes"),
}

@Composable
private fun CinemaCard(
    modifier: Modifier = Modifier,
    content: @Composable () -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    Surface(
        shape = RoundedCornerShape(18.dp),
        color = colors.surfaceContainerLow,
        border = BorderStroke(1.dp, colors.outlineVariant.copy(alpha = 0.45f)),
        modifier = modifier.fillMaxWidth(),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 14.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            content()
        }
    }
}

// =============================================================================
// 1. Emre Cinema Color Grading, Log, 3D LUT, Wheels, Curves, VFX & Scopes Panel
// =============================================================================

@Composable
fun EmreFilmGradeControls(
    filmSpec: EmreFilmEditSpec,
    scopeSnapshot: EmreFilmScopes.ScopeSnapshot?,
    copiedRecipeJson: String?,
    onFilmSpecChange: (EmreFilmEditSpec) -> Unit,
    onPickLutFile: () -> Unit,
    onCopyRecipe: () -> Unit,
    onPasteRecipe: () -> Unit,
    onRefreshScopes: () -> Unit,
    onExportCubeLut: (() -> Unit)? = null,
) {
    val colors = MaterialTheme.colorScheme
    var subTab by remember { mutableStateOf(CinemaGradeSubTab.PRESETS) }
    var presetCategory by remember { mutableStateOf(FilmPresetCategory.CINEMATIC) }
    var activeCurveChannel by remember { mutableStateOf(FilmCurveChannel.MASTER) }
    var activeScopeKind by remember { mutableStateOf(FilmScopeKind.WAVEFORM_RGB) }

    val grade = filmSpec.grade

    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        CenteredScrollablePillRow(
            modifier = Modifier.fillMaxWidth(),
            spacing = 8.dp,
            outlinedRow = true,
        ) {
            StudioPillChip(
                label = "Copy",
                selected = false,
                icon = Icons.Outlined.ContentCopy,
                onClick = onCopyRecipe,
            )
            if (copiedRecipeJson != null) {
                StudioPillChip(
                    label = "Paste",
                    selected = false,
                    icon = Icons.Outlined.AutoAwesome,
                    onClick = onPasteRecipe,
                )
            }
            if (!grade.isIdentity || !filmSpec.vfx.isIdentity) {
                StudioPillChip(
                    label = "Reset",
                    selected = false,
                    icon = Icons.Outlined.Restore,
                    onClick = {
                        onFilmSpecChange(
                            filmSpec.copy(
                                grade = FilmColorGradeSpec(),
                                vfx = FilmVfxSpec(),
                            )
                        )
                    },
                )
            }
        }

        // Sub-section pills
        StudioAdaptivePillRow(
            items = CinemaGradeSubTab.entries,
            label = { it.label },
            selected = { subTab == it },
            onClick = {
                subTab = it
                if (it == CinemaGradeSubTab.SCOPES) onRefreshScopes()
            },
        )

        when (subTab) {
            CinemaGradeSubTab.PRESETS -> {
                CinemaCard {
                    StudioAdaptivePillRow(
                        items = FilmPresetCategory.entries,
                        label = { it.label },
                        selected = { presetCategory == it },
                        onClick = { presetCategory = it },
                    )
                    val presets = remember(presetCategory) {
                        EmreFilmPresets.ALL.filter { it.category == presetCategory }
                    }
                    StudioAdaptivePillRow(
                        items = presets,
                        label = { it.name },
                        selected = { grade.activePresetId == it.id },
                        onClick = { preset ->
                            if (grade.activePresetId == preset.id) {
                                onFilmSpecChange(
                                    filmSpec.copy(
                                        grade = EmreFilmPresets.applyScaled(preset, 0f, grade)
                                    )
                                )
                            } else {
                                onFilmSpecChange(
                                    filmSpec.copy(
                                        grade = EmreFilmPresets.applyScaled(preset, 100f, grade)
                                    )
                                )
                            }
                        },
                    )
                    val activePreset = EmreFilmPresets.ALL.firstOrNull { it.id == grade.activePresetId }
                    if (activePreset != null) {
                        StudioSliderRow(
                            label = "Look Strength",
                            value = grade.presetIntensity,
                            valueRange = 0f..100f,
                            valueText = "${grade.presetIntensity.toInt()}%",
                            onValueChange = { pct ->
                                onFilmSpecChange(
                                    filmSpec.copy(
                                        grade = EmreFilmPresets.applyScaled(activePreset, pct, grade)
                                    )
                                )
                            },
                        )
                    }
                }
            }

            CinemaGradeSubTab.LOG_LUT -> {
                CinemaCard {
                    Text(
                        text = "Log Profile",
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.SemiBold,
                        color = colors.onSurface,
                    )
                    StudioAdaptivePillRow(
                        items = FilmLogProfile.entries,
                        label = { it.label },
                        selected = { grade.logProfile == it },
                        onClick = { prof ->
                            onFilmSpecChange(filmSpec.copy(grade = grade.copy(logProfile = prof)))
                        },
                    )
                    if (grade.logProfile != FilmLogProfile.NONE) {
                        StudioSliderRow(
                            label = "De-Log Mix",
                            value = grade.logStrength,
                            valueRange = 0f..100f,
                            valueText = "${grade.logStrength.toInt()}%",
                            onValueChange = {
                                onFilmSpecChange(filmSpec.copy(grade = grade.copy(logStrength = it)))
                            },
                        )
                    }
                }
                CinemaCard {
                    Text(
                        text = "3D LUT",
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.SemiBold,
                        color = colors.onSurface,
                    )
                    CenteredScrollablePillRow(
                        modifier = Modifier.fillMaxWidth(),
                        spacing = 8.dp,
                        outlinedRow = true,
                    ) {
                        StudioPillChip(
                            label = grade.customLutName ?: "Import LUT",
                            selected = grade.customLutUri != null,
                            icon = Icons.Outlined.Add,
                            onClick = onPickLutFile,
                        )
                        if (grade.customLutUri != null) {
                            StudioPillChip(
                                label = "Clear",
                                selected = false,
                                icon = Icons.Outlined.Close,
                                onClick = {
                                    onFilmSpecChange(
                                        filmSpec.copy(
                                            grade = grade.copy(customLutUri = null, customLutName = null)
                                        )
                                    )
                                },
                            )
                        }
                        if (onExportCubeLut != null) {
                            StudioPillChip(
                                label = "Save grade as .cube",
                                selected = false,
                                onClick = onExportCubeLut,
                                modifier = Modifier.testTag("cinema_export_cube_lut_button"),
                            )
                        }
                    }
                    if (grade.customLutUri != null) {
                        StudioSliderRow(
                            label = "LUT Intensity",
                            value = grade.lutIntensity,
                            valueRange = 0f..100f,
                            valueText = "${grade.lutIntensity.toInt()}%",
                            onValueChange = {
                                onFilmSpecChange(filmSpec.copy(grade = grade.copy(lutIntensity = it)))
                            },
                        )
                    }
                }
            }

            CinemaGradeSubTab.BASIC -> {
                CinemaCard {
                    Text(
                        text = "Light",
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.SemiBold,
                        color = colors.onSurface,
                    )
                    StudioSliderRow(
                        label = "Exposure",
                        value = grade.exposure,
                        valueRange = -2.5f..2.5f,
                        valueText = "%+.2f EV".format(grade.exposure),
                        onValueChange = { onFilmSpecChange(filmSpec.copy(grade = grade.copy(exposure = it))) },
                    )
                    StudioSliderRow(
                        label = "Contrast",
                        value = grade.contrast,
                        valueRange = -100f..100f,
                        valueText = "%+.0f".format(grade.contrast),
                        onValueChange = { onFilmSpecChange(filmSpec.copy(grade = grade.copy(contrast = it))) },
                    )
                    StudioSliderRow(
                        label = "Highlights",
                        value = grade.highlights,
                        valueRange = -100f..100f,
                        valueText = "%+.0f".format(grade.highlights),
                        onValueChange = { onFilmSpecChange(filmSpec.copy(grade = grade.copy(highlights = it))) },
                    )
                    StudioSliderRow(
                        label = "Shadows",
                        value = grade.shadows,
                        valueRange = -100f..100f,
                        valueText = "%+.0f".format(grade.shadows),
                        onValueChange = { onFilmSpecChange(filmSpec.copy(grade = grade.copy(shadows = it))) },
                    )
                    StudioSliderRow(
                        label = "Whites",
                        value = grade.whites,
                        valueRange = -100f..100f,
                        valueText = "%+.0f".format(grade.whites),
                        onValueChange = { onFilmSpecChange(filmSpec.copy(grade = grade.copy(whites = it))) },
                    )
                    StudioSliderRow(
                        label = "Blacks",
                        value = grade.blacks,
                        valueRange = -100f..100f,
                        valueText = "%+.0f".format(grade.blacks),
                        onValueChange = { onFilmSpecChange(filmSpec.copy(grade = grade.copy(blacks = it))) },
                    )
                }
                CinemaCard {
                    Text(
                        text = "Color",
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.SemiBold,
                        color = colors.onSurface,
                    )
                    StudioSliderRow(
                        label = "Temperature",
                        value = grade.temperature,
                        valueRange = -100f..100f,
                        valueText = "%+.0f".format(grade.temperature),
                        onValueChange = { onFilmSpecChange(filmSpec.copy(grade = grade.copy(temperature = it))) },
                    )
                    StudioSliderRow(
                        label = "Tint",
                        value = grade.tint,
                        valueRange = -100f..100f,
                        valueText = "%+.0f".format(grade.tint),
                        onValueChange = { onFilmSpecChange(filmSpec.copy(grade = grade.copy(tint = it))) },
                    )
                    StudioSliderRow(
                        label = "Vibrance",
                        value = grade.vibrance,
                        valueRange = -100f..100f,
                        valueText = "%+.0f".format(grade.vibrance),
                        onValueChange = { onFilmSpecChange(filmSpec.copy(grade = grade.copy(vibrance = it))) },
                    )
                    StudioSliderRow(
                        label = "Saturation",
                        value = grade.saturation,
                        valueRange = 0f..200f,
                        valueText = "${grade.saturation.toInt()}%",
                        onValueChange = { onFilmSpecChange(filmSpec.copy(grade = grade.copy(saturation = it))) },
                    )
                }
            }

            CinemaGradeSubTab.WHEELS -> {
                WheelCard(
                    title = "Lift",
                    wheel = grade.lift,
                    onChange = { onFilmSpecChange(filmSpec.copy(grade = grade.copy(lift = it))) },
                )
                WheelCard(
                    title = "Gamma",
                    wheel = grade.gamma,
                    onChange = { onFilmSpecChange(filmSpec.copy(grade = grade.copy(gamma = it))) },
                )
                WheelCard(
                    title = "Gain",
                    wheel = grade.gain,
                    onChange = { onFilmSpecChange(filmSpec.copy(grade = grade.copy(gain = it))) },
                )
            }

            CinemaGradeSubTab.CURVES -> {
                CinemaCard {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        StudioAdaptivePillRow(
                            items = FilmCurveChannel.entries,
                            label = { it.label },
                            selected = { activeCurveChannel == it },
                            onClick = { activeCurveChannel = it },
                            modifier = Modifier.weight(1f),
                        )
                        StudioPillChip(
                            label = "Reset",
                            selected = false,
                            onClick = {
                                onFilmSpecChange(
                                    filmSpec.copy(
                                        grade = grade.withPoints(activeCurveChannel, FilmColorGradeSpec.DEFAULT_CURVE)
                                    )
                                )
                            },
                        )
                    }
                    InteractiveFilmCurveCanvas(
                        channel = activeCurveChannel,
                        points = grade.pointsFor(activeCurveChannel),
                        onPointsChange = { pts ->
                            onFilmSpecChange(filmSpec.copy(grade = grade.withPoints(activeCurveChannel, pts)))
                        },
                    )
                }
            }

            CinemaGradeSubTab.VFX -> {
                CinemaCard {
                    Text(
                        text = "Film Emulation",
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.SemiBold,
                        color = colors.onSurface,
                    )
                    StudioSliderRow(
                        label = "Faded Film",
                        value = grade.fadedFilm,
                        valueRange = 0f..100f,
                        valueText = "${grade.fadedFilm.toInt()}%",
                        onValueChange = { onFilmSpecChange(filmSpec.copy(grade = grade.copy(fadedFilm = it))) },
                    )
                    StudioSliderRow(
                        label = "Silver Retention",
                        value = grade.bleachBypass,
                        valueRange = 0f..100f,
                        valueText = "${grade.bleachBypass.toInt()}%",
                        onValueChange = { onFilmSpecChange(filmSpec.copy(grade = grade.copy(bleachBypass = it))) },
                    )
                    StudioSliderRow(
                        label = "Cinema Vignette",
                        value = filmSpec.vfx.vignetteAmount,
                        valueRange = 0f..100f,
                        valueText = "${filmSpec.vfx.vignetteAmount.toInt()}%",
                        onValueChange = {
                            onFilmSpecChange(filmSpec.copy(vfx = filmSpec.vfx.copy(vignetteAmount = it)))
                        },
                    )
                }
                CinemaCard {
                    Text(
                        text = "Letterbox & Fades",
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.SemiBold,
                        color = colors.onSurface,
                    )
                    StudioAdaptivePillRow(
                        items = FilmLetterboxAspect.entries,
                        label = { it.label },
                        selected = { filmSpec.vfx.letterbox == it },
                        onClick = { lb ->
                            onFilmSpecChange(filmSpec.copy(vfx = filmSpec.vfx.copy(letterbox = lb)))
                        },
                    )
                    StudioSliderRow(
                        label = "Video Fade In",
                        value = filmSpec.vfx.fadeInVideoMs / 1000f,
                        valueRange = 0f..3f,
                        valueText = "%.1fs".format(filmSpec.vfx.fadeInVideoMs / 1000f),
                        onValueChange = {
                            onFilmSpecChange(filmSpec.copy(vfx = filmSpec.vfx.copy(fadeInVideoMs = (it * 1000f).toLong())))
                        },
                    )
                    StudioSliderRow(
                        label = "Video Fade Out",
                        value = filmSpec.vfx.fadeOutVideoMs / 1000f,
                        valueRange = 0f..3f,
                        valueText = "%.1fs".format(filmSpec.vfx.fadeOutVideoMs / 1000f),
                        onValueChange = {
                            onFilmSpecChange(filmSpec.copy(vfx = filmSpec.vfx.copy(fadeOutVideoMs = (it * 1000f).toLong())))
                        },
                    )
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        Text(
                            text = "Dip to White",
                            style = MaterialTheme.typography.bodyMedium,
                            color = colors.onSurface,
                        )
                        Switch(
                            checked = filmSpec.vfx.fadeToWhite,
                            onCheckedChange = {
                                onFilmSpecChange(filmSpec.copy(vfx = filmSpec.vfx.copy(fadeToWhite = it)))
                            },
                        )
                    }
                }
            }

            CinemaGradeSubTab.SCOPES -> {
                CinemaCard {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        StudioAdaptivePillRow(
                            items = FilmScopeKind.entries,
                            label = { it.label },
                            selected = { activeScopeKind == it },
                            onClick = { activeScopeKind = it },
                            modifier = Modifier.weight(1f),
                        )
                        StudioPillChip(
                            label = "Sample",
                            selected = false,
                            onClick = onRefreshScopes,
                        )
                    }
                    FilmScopesCanvas(
                        snapshot = scopeSnapshot,
                        kind = activeScopeKind,
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(150.dp),
                    )
                    if (scopeSnapshot != null) {
                        Text(
                            text = "${scopeSnapshot.minIre.toInt()}–${scopeSnapshot.maxIre.toInt()} IRE · ${"%.1f".format(scopeSnapshot.clippedHighlightsPct)}%",
                            style = MaterialTheme.typography.labelSmall,
                            color = colors.onSurfaceVariant,
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun WheelCard(
    title: String,
    wheel: FilmColorWheel,
    onChange: (FilmColorWheel) -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    CinemaCard {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(title, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold, color = colors.onSurface)
            if (!wheel.isIdentity) {
                StudioPillChip(
                    label = "Reset",
                    selected = false,
                    onClick = { onChange(FilmColorWheel()) },
                )
            }
        }
        StudioSliderRow(
            label = "Hue",
            value = wheel.hueDeg,
            valueRange = 0f..360f,
            valueText = "${wheel.hueDeg.toInt()}°",
            onValueChange = { onChange(wheel.copy(hueDeg = it)) },
        )
        StudioSliderRow(
            label = "Tint",
            value = wheel.strength,
            valueRange = 0f..100f,
            valueText = "${wheel.strength.toInt()}%",
            onValueChange = { onChange(wheel.copy(strength = it)) },
        )
        StudioSliderRow(
            label = "Luma",
            value = wheel.luma,
            valueRange = -100f..100f,
            valueText = "%+.0f".format(wheel.luma),
            onValueChange = { onChange(wheel.copy(luma = it)) },
        )
    }
}

@Composable
private fun InteractiveFilmCurveCanvas(
    channel: FilmCurveChannel,
    points: List<FilmCurvePoint>,
    onPointsChange: (List<FilmCurvePoint>) -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    val lineColor = when (channel) {
        FilmCurveChannel.MASTER -> colors.onSurface
        FilmCurveChannel.RED -> Color(0xFFFF6B6B)
        FilmCurveChannel.GREEN -> Color(0xFF69F0AE)
        FilmCurveChannel.BLUE -> Color(0xFF64B5F6)
    }
    val workingPts = remember(points) {
        if (points.size >= 3) points.sortedBy { it.x } else listOf(
            FilmCurvePoint(0f, points.firstOrNull()?.y ?: 0f),
            FilmCurvePoint(0.25f, 0.25f),
            FilmCurvePoint(0.5f, 0.5f),
            FilmCurvePoint(0.75f, 0.75f),
            FilmCurvePoint(1f, points.lastOrNull()?.y ?: 1f),
        )
    }
    var dragIndex by remember { mutableStateOf(-1) }

    Canvas(
        modifier = Modifier
            .fillMaxWidth()
            .height(148.dp)
            .clip(RoundedCornerShape(12.dp))
            .background(colors.surfaceContainerLowest)
            .pointerInput(workingPts) {
                detectDragGestures(
                    onDragStart = { offset ->
                        val nx = (offset.x / size.width.toFloat()).coerceIn(0f, 1f)
                        val ny = (1f - offset.y / size.height.toFloat()).coerceIn(0f, 1f)
                        dragIndex = workingPts.indices.minByOrNull { idx ->
                            val dx = workingPts[idx].x - nx
                            val dy = workingPts[idx].y - ny
                            dx * dx + dy * dy
                        } ?: -1
                    },
                    onDragEnd = { dragIndex = -1 },
                    onDragCancel = { dragIndex = -1 },
                    onDrag = { change, _ ->
                        change.consume()
                        val idx = dragIndex
                        if (idx in workingPts.indices) {
                            val ny = (1f - change.position.y / size.height.toFloat()).coerceIn(0f, 1f)
                            val updated = workingPts.toMutableList()
                            updated[idx] = updated[idx].copy(y = ny)
                            onPointsChange(updated)
                        }
                    },
                )
            },
    ) {
        val w = size.width
        val h = size.height
        val gridColor = colors.outlineVariant.copy(alpha = 0.28f)
        for (i in 1..3) {
            val f = i / 4f
            drawLine(gridColor, Offset(w * f, 0f), Offset(w * f, h), 1f)
            drawLine(gridColor, Offset(0f, h * f), Offset(w, h * f), 1f)
        }
        drawLine(gridColor, Offset(0f, h), Offset(w, 0f), 1.2f)

        val path = Path()
        workingPts.forEachIndexed { idx, p ->
            val px = p.x * w
            val py = (1f - p.y) * h
            if (idx == 0) path.moveTo(px, py) else path.lineTo(px, py)
        }
        drawPath(path, lineColor, style = Stroke(width = 3f))
        workingPts.forEach { p ->
            drawCircle(lineColor, radius = 6.5f, center = Offset(p.x * w, (1f - p.y) * h))
        }
    }
}

// =============================================================================
// 2. Live FilmCraft Video Scopes Canvas (Waveform, Parade, Vectorscope, Histogram)
// =============================================================================

@Composable
fun FilmScopesCanvas(
    snapshot: EmreFilmScopes.ScopeSnapshot?,
    kind: FilmScopeKind,
    modifier: Modifier = Modifier,
) {
    val colors = MaterialTheme.colorScheme
    Canvas(
        modifier = modifier
            .clip(RoundedCornerShape(12.dp))
            .background(Color(0xFF0E0E10)),
    ) {
        val w = size.width
        val h = size.height
        val graticule = Color.White.copy(alpha = 0.14f)

        if (snapshot == null) {
            drawLine(graticule, Offset(0f, h * 0.5f), Offset(w, h * 0.5f), 1f)
            return@Canvas
        }

        when (kind) {
            FilmScopeKind.WAVEFORM_LUMA, FilmScopeKind.WAVEFORM_RGB -> {
                for (i in 1..3) {
                    val y = h * (i / 4f)
                    drawLine(graticule, Offset(0f, y), Offset(w, y), 1f)
                }
                val cols = snapshot.waveCols
                val rows = snapshot.waveRows
                val cw = w / cols
                val ch = h / rows
                if (kind == FilmScopeKind.WAVEFORM_LUMA) {
                    for (r in 0 until rows) {
                        for (c in 0 until cols) {
                            val v = snapshot.lumaWave[r * cols + c]
                            if (v > 0) {
                                val a = (v / 6f).coerceIn(0.18f, 0.95f)
                                drawRect(Color.White.copy(alpha = a), Offset(c * cw, r * ch), Size(cw + 0.5f, ch + 0.5f))
                            }
                        }
                    }
                } else {
                    for (r in 0 until rows) {
                        for (c in 0 until cols) {
                            val idx = r * cols + c
                            val rv = snapshot.rWave[idx]
                            val gv = snapshot.gWave[idx]
                            val bv = snapshot.bWave[idx]
                            if (rv + gv + bv > 0) {
                                drawRect(
                                    color = Color(
                                        red = (rv / 5f).coerceIn(0f, 1f),
                                        green = (gv / 5f).coerceIn(0f, 1f),
                                        blue = (bv / 5f).coerceIn(0f, 1f),
                                        alpha = 0.9f,
                                    ),
                                    topLeft = Offset(c * cw, r * ch),
                                    size = Size(cw + 0.5f, ch + 0.5f),
                                )
                            }
                        }
                    }
                }
            }

            FilmScopeKind.PARADE_RGB -> {
                val thirdW = w / 3f
                drawLine(graticule, Offset(thirdW, 0f), Offset(thirdW, h), 1f)
                drawLine(graticule, Offset(thirdW * 2f, 0f), Offset(thirdW * 2f, h), 1f)
                val cols = snapshot.waveCols
                val rows = snapshot.waveRows
                val cw = thirdW / cols
                val ch = h / rows
                val traces = listOf(
                    Triple(snapshot.rWave, Color(0xFFFF5252), 0f),
                    Triple(snapshot.gWave, Color(0xFF69F0AE), thirdW),
                    Triple(snapshot.bWave, Color(0xFF448AFF), thirdW * 2f),
                )
                traces.forEach { (grid, tint, xOff) ->
                    for (r in 0 until rows) {
                        for (c in 0 until cols) {
                            val v = grid[r * cols + c]
                            if (v > 0) {
                                val a = (v / 6f).coerceIn(0.18f, 0.95f)
                                drawRect(tint.copy(alpha = a), Offset(xOff + c * cw, r * ch), Size(cw + 0.5f, ch + 0.5f))
                            }
                        }
                    }
                }
            }

            FilmScopeKind.VECTORSCOPE -> {
                val cx = w * 0.5f
                val cy = h * 0.5f
                val radius = min(w, h) * 0.44f
                drawCircle(graticule, radius = radius, center = Offset(cx, cy), style = Stroke(1.2f))
                drawCircle(graticule, radius = radius * 0.75f, center = Offset(cx, cy), style = Stroke(0.8f))
                drawLine(graticule, Offset(cx - radius, cy), Offset(cx + radius, cy), 1f)
                drawLine(graticule, Offset(cx, cy - radius), Offset(cx, cy + radius), 1f)

                // 123° NTSC Skin-Tone I-line
                val (dx, dy) = EmreFilmScopes.skinToneDirection()
                drawLine(
                    color = Color(0xFFFFB74D).copy(alpha = 0.55f),
                    start = Offset(cx, cy),
                    end = Offset(cx + dx * radius, cy + dy * radius),
                    strokeWidth = 1.5f,
                )

                // Rec.709 75% color targets
                EmreFilmScopes.REC709_TARGETS_75.forEach { t ->
                    val tx = cx + (t.cb / EmreFilmScopes.VECTOR_EXTENT) * radius
                    val ty = cy - (t.cr / EmreFilmScopes.VECTOR_EXTENT) * radius
                    drawRect(Color(t.argb).copy(alpha = 0.75f), Offset(tx - 4f, ty - 4f), Size(8f, 8f), style = Stroke(1.5f))
                }

                // Vectorscope density plot
                val n = snapshot.vecSize
                val cell = (radius * 2f) / n
                val x0 = cx - radius
                val y0 = cy - radius
                for (vy in 0 until n) {
                    for (vx in 0 until n) {
                        val v = snapshot.vecGrid[vy * n + vx]
                        if (v > 0) {
                            val a = (v / 8f).coerceIn(0.25f, 0.95f)
                            drawRect(Color(0xFF80CBC4).copy(alpha = a), Offset(x0 + vx * cell, y0 + vy * cell), Size(cell + 0.5f, cell + 0.5f))
                        }
                    }
                }
            }

            FilmScopeKind.HISTOGRAM -> {
                val maxBin = maxOf(
                    snapshot.histR.maxOrNull() ?: 1,
                    snapshot.histG.maxOrNull() ?: 1,
                    snapshot.histB.maxOrNull() ?: 1,
                    1,
                ).toFloat()
                val bw = w / 256f
                listOf(
                    snapshot.histR to Color(0x88FF5252),
                    snapshot.histG to Color(0x8869F0AE),
                    snapshot.histB to Color(0x88448AFF),
                    snapshot.histY to Color(0x66FFFFFF),
                ).forEach { (bins, col) ->
                    val path = Path().apply {
                        moveTo(0f, h)
                        for (i in 0 until 256) {
                            val bh = (bins[i] / maxBin).coerceIn(0f, 1f) * (h * 0.92f)
                            lineTo(i * bw, h - bh)
                        }
                        lineTo(w, h)
                        close()
                    }
                    drawPath(path, col)
                }
            }
        }
    }
}

// =============================================================================
// 3. Emre Audio DSP Panel (FilmCraft crates/audio-dsp)
// =============================================================================

@Composable
fun EmreFilmAudioDspControls(
    audioDsp: FilmAudioDspSpec,
    hasBgm: Boolean,
    onChange: (FilmAudioDspSpec) -> Unit,
    loudnessReading: EmreFilmAudioDsp.LoudnessReading? = null,
    isMeasuringLoudness: Boolean = false,
    onMeasureLoudness: (() -> Unit)? = null,
) {
    val colors = MaterialTheme.colorScheme
    val hpOptions = listOf(0, 60, 80, 100, 120)

    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        CinemaCard {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text("Mastering", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold, color = colors.onSurface)
                if (!audioDsp.isIdentity) {
                    StudioPillChip(label = "Reset", selected = false, onClick = { onChange(FilmAudioDspSpec()) })
                }
            }
            StudioSliderRow(
                label = "Gain",
                value = audioDsp.gainDb,
                valueRange = -24f..18f,
                valueText = "%+.1f dB".format(audioDsp.gainDb),
                onValueChange = { onChange(audioDsp.copy(gainDb = it)) },
            )
            StudioSliderRow(
                label = "Audio Fade In",
                value = audioDsp.fadeInMs / 1000f,
                valueRange = 0f..5f,
                valueText = "%.1fs".format(audioDsp.fadeInMs / 1000f),
                onValueChange = { onChange(audioDsp.copy(fadeInMs = (it * 1000f).toLong())) },
            )
            StudioSliderRow(
                label = "Audio Fade Out",
                value = audioDsp.fadeOutMs / 1000f,
                valueRange = 0f..5f,
                valueText = "%.1fs".format(audioDsp.fadeOutMs / 1000f),
                onValueChange = { onChange(audioDsp.copy(fadeOutMs = (it * 1000f).toLong())) },
            )
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text("Loudness Target", style = MaterialTheme.typography.labelMedium, color = colors.onSurfaceVariant)
                    if (loudnessReading != null) {
                        val lufsText = EmreFilmAudioDsp.formatLufsReadout(loudnessReading.integratedLufs)
                        val peakText = EmreFilmAudioDsp.formatPeakDbfs(loudnessReading.peakDbfs)
                        Text(
                            text = "$lufsText · Peak $peakText",
                            style = MaterialTheme.typography.labelSmall,
                            fontWeight = FontWeight.Medium,
                            color = colors.onSurface,
                            modifier = Modifier.testTag("cinema_lufs_readout"),
                        )
                    }
                }
                if (onMeasureLoudness != null) {
                    StudioPillChip(
                        label = when {
                            isMeasuringLoudness -> "Measuring…"
                            loudnessReading != null -> "Re-measure"
                            else -> "Measure LUFS"
                        },
                        selected = loudnessReading != null,
                        onClick = { if (!isMeasuringLoudness) onMeasureLoudness() },
                        modifier = Modifier.testTag("cinema_measure_lufs_button"),
                    )
                }
            }
            StudioAdaptivePillRow(
                items = FilmLoudnessTarget.entries,
                label = { it.label },
                selected = { audioDsp.loudnessTarget == it },
                onClick = { onChange(audioDsp.copy(loudnessTarget = it)) },
            )
        }

        CinemaCard {
            val eqModified = audioDsp.highPassHz > 0 ||
                abs(audioDsp.eqLowDb) >= 0.1f ||
                abs(audioDsp.eqMidDb) >= 0.1f ||
                abs(audioDsp.eqHighDb) >= 0.1f ||
                audioDsp.voiceClarity >= 0.5f
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text("EQ", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold, color = colors.onSurface)
                if (eqModified) {
                    StudioPillChip(
                        label = "Flat",
                        selected = false,
                        onClick = {
                            onChange(
                                audioDsp.copy(
                                    highPassHz = 0,
                                    eqLowDb = 0f,
                                    eqMidDb = 0f,
                                    eqHighDb = 0f,
                                    voiceClarity = 0f,
                                )
                            )
                        },
                        modifier = Modifier.testTag("cinema_eq_flat_button"),
                    )
                }
            }
            ParametricEqResponseCanvas(
                audioDsp = audioDsp,
                onChange = onChange,
            )
            StudioAdaptivePillRow(
                items = hpOptions,
                label = { if (it == 0) "HPF Off" else "${it}Hz" },
                selected = { audioDsp.highPassHz == it },
                onClick = { onChange(audioDsp.copy(highPassHz = it)) },
            )
            StudioSliderRow(
                label = "Low",
                value = audioDsp.eqLowDb,
                valueRange = -12f..12f,
                valueText = "%+.1f dB".format(audioDsp.eqLowDb),
                onValueChange = { onChange(audioDsp.copy(eqLowDb = it)) },
            )
            StudioSliderRow(
                label = "Mid",
                value = audioDsp.eqMidDb,
                valueRange = -12f..12f,
                valueText = "%+.1f dB".format(audioDsp.eqMidDb),
                onValueChange = { onChange(audioDsp.copy(eqMidDb = it)) },
            )
            StudioSliderRow(
                label = "High",
                value = audioDsp.eqHighDb,
                valueRange = -12f..12f,
                valueText = "%+.1f dB".format(audioDsp.eqHighDb),
                onValueChange = { onChange(audioDsp.copy(eqHighDb = it)) },
            )
            StudioSliderRow(
                label = "Voice Clarity",
                value = audioDsp.voiceClarity,
                valueRange = 0f..100f,
                valueText = "${audioDsp.voiceClarity.toInt()}%",
                onValueChange = { onChange(audioDsp.copy(voiceClarity = it)) },
            )
        }

        CinemaCard {
            Text("Dynamics", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold, color = colors.onSurface)
            StudioSliderRow(
                label = "Comp Threshold",
                value = audioDsp.compressorThresholdDb,
                valueRange = -36f..0f,
                valueText = if (audioDsp.compressorThresholdDb > -0.5f) "Off" else "%.0f dB".format(audioDsp.compressorThresholdDb),
                onValueChange = { onChange(audioDsp.copy(compressorThresholdDb = it)) },
            )
            if (audioDsp.compressorThresholdDb <= -0.5f) {
                StudioSliderRow(
                    label = "Comp Ratio",
                    value = audioDsp.compressorRatio,
                    valueRange = 1.5f..12f,
                    valueText = "%.1f:1".format(audioDsp.compressorRatio),
                    onValueChange = { onChange(audioDsp.copy(compressorRatio = it)) },
                )
            }
            StudioSliderRow(
                label = "Limiter Ceiling",
                value = audioDsp.limiterCeilingDb,
                valueRange = -6f..0f,
                valueText = if (audioDsp.limiterCeilingDb > -0.1f) "Off" else "%.1f dB".format(audioDsp.limiterCeilingDb),
                onValueChange = { onChange(audioDsp.copy(limiterCeilingDb = it)) },
            )
            if (hasBgm) {
                StudioSliderRow(
                    label = "BGM Volume",
                    value = audioDsp.bgmVolume,
                    valueRange = 0f..1.5f,
                    valueText = "${(audioDsp.bgmVolume * 100f).toInt()}%",
                    onValueChange = { onChange(audioDsp.copy(bgmVolume = it)) },
                )
            }
        }
    }
}

@Composable
private fun ParametricEqResponseCanvas(
    audioDsp: FilmAudioDspSpec,
    onChange: (FilmAudioDspSpec) -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    val latestSpec by rememberUpdatedState(audioDsp)
    val latestOnChange by rememberUpdatedState(onChange)

    val curvePoints = remember(
        audioDsp.highPassHz,
        audioDsp.eqLowDb,
        audioDsp.eqMidDb,
        audioDsp.eqHighDb,
        audioDsp.voiceClarity,
    ) {
        EmreFilmAudioDsp.computeEqFrequencyResponse(audioDsp, sampleCount = 96)
    }

    val lowXNorm = remember { EmreFilmAudioDsp.freqToNormalizedLogX(EmreFilmAudioDsp.EQ_LOW_FREQ_HZ) }
    val midXNorm = remember { EmreFilmAudioDsp.freqToNormalizedLogX(EmreFilmAudioDsp.EQ_MID_FREQ_HZ) }
    val voiceXNorm = remember { EmreFilmAudioDsp.freqToNormalizedLogX(EmreFilmAudioDsp.EQ_VOICE_FREQ_HZ) }
    val highXNorm = remember { EmreFilmAudioDsp.freqToNormalizedLogX(EmreFilmAudioDsp.EQ_HIGH_FREQ_HZ) }
    val gridFreqsNorm = remember {
        listOf(50.0, 100.0, 500.0, 1_000.0, 4_000.0, 10_000.0).map {
            EmreFilmAudioDsp.freqToNormalizedLogX(it)
        }
    }

    var activeBand by remember { mutableStateOf<Int?>(null) } // 0 = Low, 1 = Mid, 2 = High

    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Surface(
            shape = RoundedCornerShape(12.dp),
            color = colors.surface,
            border = BorderStroke(1.dp, colors.outlineVariant.copy(alpha = 0.7f)),
            modifier = Modifier
                .fillMaxWidth()
                .height(132.dp)
                .testTag("cinema_eq_curve_canvas"),
        ) {
            Box(modifier = Modifier.fillMaxSize()) {
                val strokeColor = colors.onSurface
                val fillColor = colors.onSurface.copy(alpha = 0.10f)
                val gridColor = colors.outlineVariant.copy(alpha = 0.45f)
                val zeroLineColor = colors.onSurfaceVariant.copy(alpha = 0.55f)
                val surfaceBg = colors.surface
                val activeHpHz = maxOf(audioDsp.highPassHz, if (audioDsp.voiceClarity >= 10f) 80 else 0)
                val hpXNorm = if (activeHpHz > 0) {
                    EmreFilmAudioDsp.freqToNormalizedLogX(activeHpHz.toDouble())
                } else null

                Canvas(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(horizontal = 8.dp, vertical = 10.dp)
                        .pointerInput(Unit) {
                            detectDragGestures(
                                onDragStart = { start ->
                                    val w = size.width.toFloat().coerceAtLeast(1f)
                                    val nx = (start.x / w).coerceIn(0f, 1f)
                                    val dLow = abs(nx - lowXNorm)
                                    val dMid = abs(nx - midXNorm)
                                    val dHigh = abs(nx - highXNorm)
                                    activeBand = when {
                                        dLow <= dMid && dLow <= dHigh -> 0
                                        dMid <= dHigh -> 1
                                        else -> 2
                                    }
                                },
                                onDragEnd = { activeBand = null },
                                onDragCancel = { activeBand = null },
                                onDrag = { change, _ ->
                                    val band = activeBand ?: return@detectDragGestures
                                    change.consume()
                                    val h = size.height.toFloat().coerceAtLeast(1f)
                                    val normY = (change.position.y / h).coerceIn(0f, 1f)
                                    val db = ((0.5f - normY) * 2f * EmreFilmAudioDsp.EQ_CURVE_MAX_DB)
                                        .coerceIn(-12f, 12f)
                                    val roundedDb = (db * 2f).toInt() / 2f
                                    val cur = latestSpec
                                    latestOnChange(
                                        when (band) {
                                            0 -> cur.copy(eqLowDb = roundedDb)
                                            1 -> cur.copy(eqMidDb = roundedDb)
                                            else -> cur.copy(eqHighDb = roundedDb)
                                        }
                                    )
                                }
                            )
                        }
                ) {
                    val w = size.width
                    val h = size.height
                    val maxDb = EmreFilmAudioDsp.EQ_CURVE_MAX_DB

                    fun dbToY(db: Float): Float =
                        ((0.5f - (db / (2f * maxDb))) * h).coerceIn(0f, h)

                    val zeroY = dbToY(0f)

                    // Logarithmic vertical frequency gridlines
                    for (gx in gridFreqsNorm) {
                        val x = gx * w
                        drawLine(
                            color = gridColor,
                            start = Offset(x, 0f),
                            end = Offset(x, h),
                            strokeWidth = 1f,
                        )
                    }

                    // Horizontal dB gridlines (+12, 0, -12)
                    drawLine(
                        color = gridColor,
                        start = Offset(0f, dbToY(12f)),
                        end = Offset(w, dbToY(12f)),
                        strokeWidth = 1f,
                    )
                    drawLine(
                        color = zeroLineColor,
                        start = Offset(0f, zeroY),
                        end = Offset(w, zeroY),
                        strokeWidth = 1.4f,
                    )
                    drawLine(
                        color = gridColor,
                        start = Offset(0f, dbToY(-12f)),
                        end = Offset(w, dbToY(-12f)),
                        strokeWidth = 1f,
                    )

                    // Dashed high-pass cutoff marker when HPF is active
                    if (hpXNorm != null) {
                        val hx = hpXNorm * w
                        drawLine(
                            color = strokeColor.copy(alpha = 0.45f),
                            start = Offset(hx, 0f),
                            end = Offset(hx, h),
                            strokeWidth = 1.5f,
                            pathEffect = PathEffect.dashPathEffect(floatArrayOf(6f, 6f), 0f),
                        )
                    }

                    // Frequency response curve + fill to 0 dB line
                    if (curvePoints.size >= 2) {
                        val strokePath = Path()
                        val fillPath = Path()
                        curvePoints.forEachIndexed { idx, pt ->
                            val x = pt.normalizedX * w
                            val y = dbToY(pt.magnitudeDb)
                            if (idx == 0) {
                                strokePath.moveTo(x, y)
                                fillPath.moveTo(x, zeroY)
                                fillPath.lineTo(x, y)
                            } else {
                                strokePath.lineTo(x, y)
                                fillPath.lineTo(x, y)
                            }
                        }
                        fillPath.lineTo(curvePoints.last().normalizedX * w, zeroY)
                        fillPath.close()

                        drawPath(path = fillPath, color = fillColor)
                        drawPath(
                            path = strokePath,
                            color = strokeColor,
                            style = Stroke(
                                width = 2.dp.toPx(),
                                cap = StrokeCap.Round,
                                join = StrokeJoin.Round,
                            ),
                        )
                    }

                    // Interactive band nodes (Low 100Hz, Mid 1kHz, High 8kHz)
                    val bandNodes = listOf(
                        Triple(0, lowXNorm, audioDsp.eqLowDb),
                        Triple(1, midXNorm, audioDsp.eqMidDb),
                        Triple(2, highXNorm, audioDsp.eqHighDb),
                    )
                    for ((idx, nx, db) in bandNodes) {
                        val cx = nx * w
                        val cy = dbToY(db)
                        val isSelected = activeBand == idx
                        val radius = if (isSelected) 6.dp.toPx() else 4.5.dp.toPx()
                        drawCircle(color = surfaceBg, radius = radius + 1.5.dp.toPx(), center = Offset(cx, cy))
                        drawCircle(
                            color = strokeColor,
                            radius = radius,
                            center = Offset(cx, cy),
                            style = if (isSelected || abs(db) >= 0.1f) {
                                androidx.compose.ui.graphics.drawscope.Fill
                            } else {
                                Stroke(width = 1.8.dp.toPx())
                            },
                        )
                    }

                    // Subtle presence indicator at 3.2kHz when Voice Clarity is active
                    if (audioDsp.voiceClarity >= 0.5f) {
                        val boostDb = (audioDsp.voiceClarity / 100f) * 5.5f
                        val vx = voiceXNorm * w
                        val vy = dbToY(boostDb)
                        drawCircle(
                            color = strokeColor.copy(alpha = 0.7f),
                            radius = 3.2.dp.toPx(),
                            center = Offset(vx, vy),
                            style = Stroke(width = 1.4.dp.toPx()),
                        )
                    }
                }

                // Compact right-edge dB labels
                Column(
                    modifier = Modifier
                        .align(Alignment.CenterEnd)
                        .padding(end = 6.dp, top = 4.dp, bottom = 4.dp)
                        .fillMaxSize(),
                    verticalArrangement = Arrangement.SpaceBetween,
                    horizontalAlignment = Alignment.End,
                ) {
                    Text("+12", fontSize = 9.sp, color = colors.onSurfaceVariant.copy(alpha = 0.75f))
                    Text("0dB", fontSize = 9.sp, color = colors.onSurfaceVariant.copy(alpha = 0.85f))
                    Text("-12", fontSize = 9.sp, color = colors.onSurfaceVariant.copy(alpha = 0.75f))
                }
            }
        }

        // Frequency axis labels
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 4.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            listOf("20Hz", "100Hz", "1kHz", "8kHz", "20kHz").forEach { label ->
                Text(
                    text = label,
                    fontSize = 9.sp,
                    color = colors.onSurfaceVariant.copy(alpha = 0.75f),
                )
            }
        }
    }
}

// =============================================================================
// 4. Emre Captions Panel (SRT / WebVTT Import & Timed Burn-In)
// =============================================================================

@Composable
fun EmreFilmCaptionsControls(
    filmSpec: EmreFilmEditSpec,
    currentPositionMs: Long,
    onFilmSpecChange: (EmreFilmEditSpec) -> Unit,
    onImportSubtitleFile: () -> Unit,
    onSeekTo: (Long) -> Unit,
    onExportSubtitleFile: (() -> Unit)? = null,
) {
    val colors = MaterialTheme.colorScheme
    var newCueText by remember { mutableStateOf("") }

    CinemaCard {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = if (filmSpec.captions.isEmpty()) "Captions" else "Captions · ${filmSpec.captions.size}",
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.SemiBold,
                color = colors.onSurface,
            )
            Row(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                if (onExportSubtitleFile != null && filmSpec.captions.isNotEmpty()) {
                    StudioPillChip(
                        label = "Export .srt",
                        selected = false,
                        onClick = onExportSubtitleFile,
                        modifier = Modifier.testTag("cinema_export_srt_button"),
                    )
                }
                StudioPillChip(
                    label = "Import",
                    selected = false,
                    icon = Icons.Outlined.Add,
                    onClick = onImportSubtitleFile,
                )
            }
        }

        StudioAdaptivePillRow(
            items = FilmCaptionStyle.entries,
            label = { it.label },
            selected = { filmSpec.captionStyle == it },
            onClick = { onFilmSpecChange(filmSpec.copy(captionStyle = it)) },
        )

        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Text("Burn-In", style = MaterialTheme.typography.bodyMedium, color = colors.onSurface)
            Switch(
                checked = filmSpec.burnInCaptions,
                onCheckedChange = { onFilmSpecChange(filmSpec.copy(burnInCaptions = it)) },
            )
        }

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            OutlinedTextField(
                value = newCueText,
                onValueChange = { newCueText = it },
                placeholder = { Text("Caption") },
                singleLine = true,
                shape = RoundedCornerShape(22.dp),
                colors = OutlinedTextFieldDefaults.colors(
                    focusedContainerColor = colors.surfaceContainerLow,
                    unfocusedContainerColor = colors.surfaceContainerLow,
                    focusedBorderColor = colors.primary,
                    unfocusedBorderColor = colors.outlineVariant.copy(alpha = 0.75f),
                ),
                modifier = Modifier.weight(1f),
            )
            StudioPillChip(
                label = "Add",
                selected = newCueText.isNotBlank(),
                onClick = {
                    val trimmed = newCueText.trim()
                    if (trimmed.isNotEmpty()) {
                        val nextId = (filmSpec.captions.maxOfOrNull { it.id } ?: 0L) + 1L
                        val cue = FilmCaptionCue(
                            id = nextId,
                            startMs = currentPositionMs,
                            endMs = currentPositionMs + 3000L,
                            text = trimmed,
                        )
                        onFilmSpecChange(filmSpec.copy(captions = (filmSpec.captions + cue).sortedBy { it.startMs }))
                        newCueText = ""
                    }
                },
            )
        }

        filmSpec.captions.take(8).forEach { cue ->
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(12.dp))
                    .background(colors.surfaceContainer)
                    .clickable { onSeekTo(cue.startMs) }
                    .padding(horizontal = 10.dp, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "${EmreFilmCaptionsAndTime.formatTimecode(cue.startMs, filmSpec.frameRate)} → ${EmreFilmCaptionsAndTime.formatTimecode(cue.endMs, filmSpec.frameRate)}",
                        style = MaterialTheme.typography.labelSmall,
                        color = colors.onSurfaceVariant,
                    )
                    Text(
                        text = cue.text,
                        style = MaterialTheme.typography.bodySmall,
                        color = colors.onSurface,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                IconButton(
                    onClick = {
                        onFilmSpecChange(filmSpec.copy(captions = filmSpec.captions.filterNot { it.id == cue.id }))
                    },
                    modifier = Modifier.size(30.dp),
                ) {
                    Icon(Icons.Outlined.Delete, contentDescription = "Delete caption", tint = colors.onSurfaceVariant, modifier = Modifier.size(16.dp))
                }
            }
        }
    }
}

// =============================================================================
// 5. SMPTE Timecode Frame-Step & Timeline Markers Bar (for Trim Tab)
// =============================================================================

@Composable
fun EmreFilmTimecodeAndMarkersCard(
    filmSpec: EmreFilmEditSpec,
    currentPositionMs: Long,
    durationMs: Long,
    onFilmSpecChange: (EmreFilmEditSpec) -> Unit,
    onSeekTo: (Long) -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    CinemaCard {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = EmreFilmCaptionsAndTime.formatTimecode(currentPositionMs, filmSpec.frameRate),
                style = MaterialTheme.typography.titleSmall.copy(
                    fontFeatureSettings = "tnum",
                    fontWeight = FontWeight.Bold,
                ),
                color = colors.onSurface,
            )
            CenteredScrollablePillRow(
                spacing = 8.dp,
                outlinedRow = true,
            ) {
                StudioPillChip(
                    label = "-1f",
                    selected = false,
                    onClick = {
                        onSeekTo(EmreFilmCaptionsAndTime.stepFrames(currentPositionMs, -1, filmSpec.frameRate, durationMs))
                    },
                )
                StudioPillChip(
                    label = "+1f",
                    selected = false,
                    onClick = {
                        onSeekTo(EmreFilmCaptionsAndTime.stepFrames(currentPositionMs, +1, filmSpec.frameRate, durationMs))
                    },
                )
                StudioPillChip(
                    label = "Mark",
                    selected = false,
                    icon = Icons.Outlined.Add,
                    onClick = {
                        val nextId = (filmSpec.markers.maxOfOrNull { it.id } ?: 0L) + 1L
                        val marker = FilmTimelineMarker(
                            id = nextId,
                            timeMs = currentPositionMs,
                            label = "M$nextId",
                        )
                        onFilmSpecChange(filmSpec.copy(markers = (filmSpec.markers + marker).sortedBy { it.timeMs }))
                    },
                )
            }
        }

        StudioAdaptivePillRow(
            items = FilmFrameRate.entries,
            label = { "${it.label} fps" },
            selected = { filmSpec.frameRate == it },
            onClick = { onFilmSpecChange(filmSpec.copy(frameRate = it)) },
        )

        if (filmSpec.markers.isNotEmpty()) {
            StudioAdaptivePillRow(
                items = filmSpec.markers,
                label = { "${it.label} · ${EmreFilmCaptionsAndTime.formatTimecode(it.timeMs, filmSpec.frameRate)}" },
                selected = { abs(it.timeMs - currentPositionMs) < 120L },
                onClick = { onSeekTo(it.timeMs) },
            )
        }
    }
}

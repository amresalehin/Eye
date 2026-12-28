package com.amresalehin.emregallery.ai.chat

import android.graphics.BitmapFactory
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.basicMarquee
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import coil.compose.AsyncImage
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.util.Locale
import kotlin.math.max
import com.amresalehin.emregallery.ai.client.*
import com.amresalehin.emregallery.ai.settings.*

/**
 * Rich generative UI artifacts rendered inline inside Ask Emre chat bubbles
 * (closing PoLang's OpenUI / PhotoGrid / draw_chart / EditPhoto / CleanupPlan parity gap
 * in pure monochrome Jetpack Compose with zero WebView overhead).
 */
sealed class EmreChatArtifact {
    data class PhotoGrid(
        val title: String,
        val totalCount: Int,
        val mediaUris: List<String>,
        val filterSummary: String = ""
    ) : EmreChatArtifact()

    data class ChartCard(
        val chartType: String, // "bar" | "line" | "pie"
        val title: String,
        val labels: List<String>,
        val values: List<Float>,
        val unit: String = ""
    ) : EmreChatArtifact()

    data class EditedPhoto(
        val sourceUri: String,
        val editedFilePath: String,
        val adjustmentsSummary: String
    ) : EmreChatArtifact()

    data class CleanupPlan(
        val title: String,
        val candidateCount: Int,
        val reclaimableBytes: Long,
        val protectedCount: Int,
        val sampleUris: List<String> = emptyList()
    ) : EmreChatArtifact()
}

@Composable
fun EmreChatArtifactCard(
    artifact: EmreChatArtifact,
    onOpenMediaUri: (String) -> Unit = {},
    modifier: Modifier = Modifier
) {
    Surface(
        shape = RoundedCornerShape(18.dp),
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f)),
        modifier = modifier.fillMaxWidth()
    ) {
        when (artifact) {
            is EmreChatArtifact.PhotoGrid -> PhotoGridArtifactContent(artifact, onOpenMediaUri)
            is EmreChatArtifact.ChartCard -> ChartArtifactContent(artifact)
            is EmreChatArtifact.EditedPhoto -> EditedPhotoArtifactContent(artifact, onOpenMediaUri)
            is EmreChatArtifact.CleanupPlan -> CleanupPlanArtifactContent(artifact, onOpenMediaUri)
        }
    }
}

@Composable
private fun PhotoGridArtifactContent(
    artifact: EmreChatArtifact.PhotoGrid,
    onOpenMediaUri: (String) -> Unit
) {
    val shown = artifact.mediaUris.take(9)
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(12.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = artifact.title,
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.SemiBold,
                color = MaterialTheme.colorScheme.onSurface,
                maxLines = 1,
                softWrap = false,
                modifier = Modifier.weight(1f).basicMarquee(iterations = Int.MAX_VALUE)
            )
            Surface(
                shape = CircleShape,
                color = MaterialTheme.colorScheme.surfaceContainerHigh
            ) {
                Text(
                    text = "${artifact.totalCount}",
                    style = MaterialTheme.typography.labelSmall,
                    fontWeight = FontWeight.Medium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(horizontal = 9.dp, vertical = 3.dp)
                )
            }
        }

        if (artifact.filterSummary.isNotBlank()) {
            Text(
                text = artifact.filterSummary,
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                softWrap = false,
                modifier = Modifier.basicMarquee(iterations = Int.MAX_VALUE)
            )
        }

        shown.chunked(3).forEach { rowUris ->
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                rowUris.forEach { uri ->
                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .aspectRatio(1f)
                            .clip(RoundedCornerShape(10.dp))
                            .background(MaterialTheme.colorScheme.surfaceContainerHigh)
                            .clickable { onOpenMediaUri(uri) }
                    ) {
                        AsyncImage(
                            model = uri,
                            contentDescription = null,
                            contentScale = ContentScale.Crop,
                            modifier = Modifier.fillMaxSize()
                        )
                    }
                }
                repeat(3 - rowUris.size) {
                    Spacer(modifier = Modifier.weight(1f))
                }
            }
        }
    }
}

@Composable
private fun ChartArtifactContent(artifact: EmreChatArtifact.ChartCard) {
    val pairCount = minOf(artifact.labels.size, artifact.values.size)
    val labels = artifact.labels.take(pairCount)
    val values = artifact.values.take(pairCount)
    val primaryInk = MaterialTheme.colorScheme.onSurface
    val mutedInk = MaterialTheme.colorScheme.onSurfaceVariant
    val gridInk = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f)
    val barShades = listOf(
        primaryInk.copy(alpha = 0.90f),
        primaryInk.copy(alpha = 0.68f),
        primaryInk.copy(alpha = 0.48f),
        primaryInk.copy(alpha = 0.32f),
        primaryInk.copy(alpha = 0.20f)
    )

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(14.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = artifact.title,
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.SemiBold,
                color = primaryInk,
                maxLines = 1,
                softWrap = false,
                modifier = Modifier.weight(1f).basicMarquee(iterations = Int.MAX_VALUE)
            )
            if (artifact.unit.isNotBlank()) {
                Text(
                    text = artifact.unit,
                    style = MaterialTheme.typography.labelSmall,
                    color = mutedInk
                )
            }
        }

        if (pairCount == 0) {
            Text(
                text = "No chart data",
                style = MaterialTheme.typography.bodySmall,
                color = mutedInk
            )
            return
        }

        val maxVal = max(1e-3f, values.maxOrNull() ?: 1f)
        when (artifact.chartType.lowercase(Locale.US)) {
            "pie" -> {
                val total = max(1e-3f, values.sum())
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(14.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Canvas(modifier = Modifier.size(116.dp)) {
                        var startAngle = -90f
                        values.forEachIndexed { idx, v ->
                            val sweep = (v / total) * 360f
                            drawArc(
                                color = barShades[idx % barShades.size],
                                startAngle = startAngle,
                                sweepAngle = sweep,
                                useCenter = true,
                                size = size
                            )
                            startAngle += sweep
                        }
                    }
                    Column(
                        modifier = Modifier.weight(1f),
                        verticalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        labels.take(5).forEachIndexed { idx, lbl ->
                            val pct = ((values[idx] / total) * 100f).toInt()
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                Box(
                                    modifier = Modifier
                                        .size(8.dp)
                                        .clip(CircleShape)
                                        .background(barShades[idx % barShades.size])
                                )
                                Text(
                                    text = "$lbl · $pct%",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = primaryInk,
                                    maxLines = 1,
                                    softWrap = false,
                                    modifier = Modifier.basicMarquee(iterations = Int.MAX_VALUE)
                                )
                            }
                        }
                    }
                }
            }

            "line" -> {
                Canvas(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(132.dp)
                ) {
                    val padH = 10.dp.toPx()
                    val padV = 12.dp.toPx()
                    val chartW = (size.width - padH * 2).coerceAtLeast(1f)
                    val chartH = (size.height - padV * 2).coerceAtLeast(1f)
                    // Subtle baseline & midpoint guides
                    drawLine(gridInk, Offset(padH, padV + chartH), Offset(padH + chartW, padV + chartH), 1.dp.toPx())
                    drawLine(gridInk, Offset(padH, padV + chartH * 0.5f), Offset(padH + chartW, padV + chartH * 0.5f), 0.75.dp.toPx())

                    val stepX = if (values.size > 1) chartW / (values.size - 1) else 0f
                    val path = Path()
                    values.forEachIndexed { idx, v ->
                        val x = padH + idx * stepX
                        val y = padV + chartH * (1f - (v / maxVal).coerceIn(0f, 1f))
                        if (idx == 0) path.moveTo(x, y) else path.lineTo(x, y)
                    }
                    drawPath(path, color = primaryInk, style = Stroke(width = 2.5.dp.toPx(), cap = StrokeCap.Round))
                    values.forEachIndexed { idx, v ->
                        val x = padH + idx * stepX
                        val y = padV + chartH * (1f - (v / maxVal).coerceIn(0f, 1f))
                        drawCircle(color = primaryInk, radius = 3.5.dp.toPx(), center = Offset(x, y))
                    }
                }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Text(labels.first(), style = MaterialTheme.typography.labelSmall, color = mutedInk, maxLines = 1)
                    if (labels.size > 2) {
                        Text(labels[labels.size / 2], style = MaterialTheme.typography.labelSmall, color = mutedInk, maxLines = 1)
                    }
                    if (labels.size > 1) {
                        Text(labels.last(), style = MaterialTheme.typography.labelSmall, color = mutedInk, maxLines = 1)
                    }
                }
            }

            else -> {
                // Monochrome rounded vertical bar chart
                Canvas(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(132.dp)
                ) {
                    val slotW = size.width / values.size
                    val barW = (slotW * 0.58f).coerceIn(6.dp.toPx(), 34.dp.toPx())
                    val topPad = 8.dp.toPx()
                    val chartH = (size.height - topPad).coerceAtLeast(1f)
                    drawLine(gridInk, Offset(0f, size.height), Offset(size.width, size.height), 1.dp.toPx())
                    values.forEachIndexed { idx, v ->
                        val h = (chartH * (v / maxVal).coerceIn(0f, 1f)).coerceAtLeast(3.dp.toPx())
                        val left = idx * slotW + (slotW - barW) / 2f
                        drawRoundRect(
                            color = primaryInk.copy(alpha = 0.85f),
                            topLeft = Offset(left, size.height - h),
                            size = Size(barW, h),
                            cornerRadius = CornerRadius(6.dp.toPx(), 6.dp.toPx())
                        )
                    }
                }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    labels.take(6).forEach { lbl ->
                        Text(
                            text = lbl.take(8),
                            style = MaterialTheme.typography.labelSmall,
                            color = mutedInk,
                            maxLines = 1,
                            softWrap = false,
                            modifier = Modifier.basicMarquee(iterations = Int.MAX_VALUE)
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun EditedPhotoArtifactContent(
    artifact: EmreChatArtifact.EditedPhoto,
    onOpenMediaUri: (String) -> Unit
) {
    val bmp by produceState<android.graphics.Bitmap?>(initialValue = null, artifact.editedFilePath) {
        value = withContext(Dispatchers.IO) {
            val f = File(artifact.editedFilePath)
            if (f.exists()) runCatching { BitmapFactory.decodeFile(f.absolutePath) }.getOrNull() else null
        }
    }
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(12.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = "Emre Develop Preview",
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.SemiBold,
                color = MaterialTheme.colorScheme.onSurface
            )
            Surface(
                shape = CircleShape,
                color = MaterialTheme.colorScheme.inverseSurface
            ) {
                Text(
                    text = "Edited",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.inverseOnSurface,
                    modifier = Modifier.padding(horizontal = 9.dp, vertical = 3.dp)
                )
            }
        }

        if (bmp != null) {
            Image(
                bitmap = bmp!!.asImageBitmap(),
                contentDescription = artifact.adjustmentsSummary,
                contentScale = ContentScale.Crop,
                modifier = Modifier
                    .fillMaxWidth()
                    .height(210.dp)
                    .clip(RoundedCornerShape(12.dp))
                    .clickable { onOpenMediaUri(artifact.editedFilePath) }
            )
        }

        if (artifact.adjustmentsSummary.isNotBlank()) {
            Text(
                text = artifact.adjustmentsSummary,
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }
}

@Composable
private fun CleanupPlanArtifactContent(
    artifact: EmreChatArtifact.CleanupPlan,
    onOpenMediaUri: (String) -> Unit
) {
    val mb = artifact.reclaimableBytes / (1024.0 * 1024.0)
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(14.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = artifact.title,
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.SemiBold,
                color = MaterialTheme.colorScheme.onSurface
            )
            Surface(
                shape = CircleShape,
                color = MaterialTheme.colorScheme.inverseSurface
            ) {
                Text(
                    text = String.format(Locale.US, "%.1f MB", mb),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.inverseOnSurface,
                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 3.dp)
                )
            }
        }
        Text(
            text = "${artifact.candidateCount} candidates · ${artifact.protectedCount} face-tagged protected",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        if (artifact.sampleUris.isNotEmpty()) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                artifact.sampleUris.take(4).forEach { uri ->
                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .aspectRatio(1f)
                            .clip(RoundedCornerShape(10.dp))
                            .background(MaterialTheme.colorScheme.surfaceContainerHigh)
                            .clickable { onOpenMediaUri(uri) }
                    ) {
                        AsyncImage(
                            model = uri,
                            contentDescription = null,
                            contentScale = ContentScale.Crop,
                            modifier = Modifier.fillMaxSize()
                        )
                    }
                }
            }
        }
    }
}

package com.amresalehin.emre.ai.connections

import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas as AndroidCanvas
import android.graphics.DashPathEffect
import android.graphics.Paint
import android.graphics.Path as AndroidPath
import android.graphics.PorterDuff
import android.graphics.PorterDuffXfermode
import android.graphics.Rect as AndroidRect
import android.graphics.RectF
import android.graphics.Typeface
import android.net.Uri
import android.os.Build
import android.util.Size
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animate
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.basicMarquee
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculateCentroid
import androidx.compose.foundation.gestures.calculatePan
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.AutoAwesome
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.DateRange
import androidx.compose.material.icons.outlined.Description
import androidx.compose.material.icons.outlined.Folder
import androidx.compose.material.icons.outlined.Fullscreen
import androidx.compose.material.icons.outlined.FullscreenExit
import androidx.compose.material.icons.outlined.Image
import androidx.compose.material.icons.outlined.KeyboardArrowDown
import androidx.compose.material.icons.outlined.KeyboardArrowUp
import androidx.compose.material.icons.outlined.Language
import androidx.compose.material.icons.outlined.Layers
import androidx.compose.material.icons.outlined.LocationOn
import androidx.compose.material.icons.outlined.Person
import androidx.compose.material.icons.outlined.Photo
import androidx.compose.material.icons.outlined.PlayArrow
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material.icons.outlined.Schedule
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material.icons.outlined.Star
import androidx.compose.material.icons.outlined.Tune
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.material3.ripple
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.core.content.FileProvider
import androidx.lifecycle.viewmodel.compose.viewModel
import coil.compose.AsyncImage
import coil.request.ImageRequest
import coil.size.Precision
import com.amresalehin.emre.AskEmreIntent
import com.amresalehin.emre.core.catalog.MediaItem
import com.amresalehin.emre.notes.KnowledgeUri
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import java.io.File
import java.util.Locale
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.hypot
import kotlin.math.min
import kotlin.math.sin
import com.amresalehin.emre.core.ui.EmreMicIcon
import com.amresalehin.emre.core.ui.rememberVoiceInputController
import com.amresalehin.emre.files.explorer.CenteredScrollablePillRow
import com.amresalehin.emre.files.explorer.FileToolScrollableChoicePillRow
import com.amresalehin.emre.gallery.home.FastScrollSection
import com.amresalehin.emre.gallery.home.HomeFastScrollbar
import com.amresalehin.emre.notes.InAppMarkdownNoteDialog
import com.amresalehin.emre.notes.isInAppEditableTextFile
import com.amresalehin.emre.batchorganizer.FileToolTextField


internal const val VISUAL_MIN_ZOOM = 0.015f
internal const val VISUAL_MAX_ZOOM = 8.0f

internal val HEX_UNIT_COS = FloatArray(6) { i ->
    cos((i * 60f - 30f) * (PI.toFloat() / 180f))
}
internal val HEX_UNIT_SIN = FloatArray(6) { i ->
    sin((i * 60f - 30f) * (PI.toFloat() / 180f))
}

internal data class ResolvedVisualEdge(
    val edge: VisualGraphEdge,
    val src: VisualGraphNode,
    val dst: VisualGraphNode
)

internal val VISUAL_KIND_COUNT = GraphNodeKind.entries.size

// Strictly monochrome neutral palettes aligned with Theme.kt (pure grays, R == G == B).
internal val VISUAL_CLUSTER_PALETTE_DARK = intArrayOf(
    0xFFE2E2E2.toInt(),
    0xFFD0D0D0.toInt(),
    0xFFBEBEBE.toInt(),
    0xFFACACAC.toInt(),
    0xFF9A9A9A.toInt(),
    0xFFD8D8D8.toInt(),
    0xFFC6C6C6.toInt(),
    0xFFB4B4B4.toInt()
)

internal val VISUAL_CLUSTER_PALETTE_LIGHT = intArrayOf(
    0xFF242424.toInt(),
    0xFF383838.toInt(),
    0xFF4C4C4C.toInt(),
    0xFF606060.toInt(),
    0xFF747474.toInt(),
    0xFF2E2E2E.toInt(),
    0xFF424242.toInt(),
    0xFF565656.toInt()
)

internal fun visualKindColorArgb(kind: GraphNodeKind, isDark: Boolean): Int = if (isDark) {
    when (kind) {
        GraphNodeKind.PHOTO -> 0xFFEDEDED.toInt()
        GraphNodeKind.NOTE -> 0xFFE0E0E0.toInt()
        GraphNodeKind.PERSON -> 0xFFD4D4D4.toInt()
        GraphNodeKind.LOCATION -> 0xFFC8C8C8.toInt()
        GraphNodeKind.WEB_CLIP -> 0xFFBCBCBC.toInt()
        GraphNodeKind.FILE -> 0xFFB0B0B0.toInt()
        GraphNodeKind.CONCEPT -> 0xFFDADADA.toInt()
        GraphNodeKind.EVENT -> 0xFFC2C2C2.toInt()
        GraphNodeKind.DATE -> 0xFFA4A4A4.toInt()
        GraphNodeKind.TAG -> 0xFF989898.toInt()
        GraphNodeKind.CAMERA -> 0xFF8C8C8C.toInt()
    }
} else {
    when (kind) {
        GraphNodeKind.PHOTO -> 0xFF141414.toInt()
        GraphNodeKind.NOTE -> 0xFF202020.toInt()
        GraphNodeKind.PERSON -> 0xFF2C2C2C.toInt()
        GraphNodeKind.LOCATION -> 0xFF383838.toInt()
        GraphNodeKind.WEB_CLIP -> 0xFF444444.toInt()
        GraphNodeKind.FILE -> 0xFF505050.toInt()
        GraphNodeKind.CONCEPT -> 0xFF262626.toInt()
        GraphNodeKind.EVENT -> 0xFF3E3E3E.toInt()
        GraphNodeKind.DATE -> 0xFF585858.toInt()
        GraphNodeKind.TAG -> 0xFF626262.toInt()
        GraphNodeKind.CAMERA -> 0xFF6C6C6C.toInt()
    }
}

internal fun blendArgb(baseArgb: Int, overlayArgb: Int, ratio: Float): Int {
    val inv = 1f - ratio
    val r = (((baseArgb ushr 16) and 0xFF) * inv + ((overlayArgb ushr 16) and 0xFF) * ratio).toInt()
    val g = (((baseArgb ushr 8) and 0xFF) * inv + ((overlayArgb ushr 8) and 0xFF) * ratio).toInt()
    val b = ((baseArgb and 0xFF) * inv + (overlayArgb and 0xFF) * ratio).toInt()
    return (0xFF shl 24) or ((r and 0xFF) shl 16) or ((g and 0xFF) shl 8) or (b and 0xFF)
}

internal fun withArgbAlpha(argb: Int, alpha: Int): Int =
    ((alpha.coerceIn(0, 255)) shl 24) or (argb and 0x00FFFFFF)

internal fun visualKindGlyph(kind: GraphNodeKind): String = when (kind) {
    GraphNodeKind.PHOTO -> "P"
    GraphNodeKind.NOTE -> "N"
    GraphNodeKind.PERSON -> "@"
    GraphNodeKind.LOCATION -> "L"
    GraphNodeKind.DATE -> "D"
    GraphNodeKind.CAMERA -> "C"
    GraphNodeKind.EVENT -> "E"
    GraphNodeKind.CONCEPT -> "✦"
    GraphNodeKind.TAG -> "#"
    GraphNodeKind.WEB_CLIP -> "W"
    GraphNodeKind.FILE -> "F"
}

internal class VisualCanvasScratch {
    var gridBuf = FloatArray(1024)
    var baseEdgeBuf = FloatArray(8192)
    var similarEdgeBuf = FloatArray(2048)
    val tinyNodeByKindBuf = Array(VISUAL_KIND_COUNT) { FloatArray(512) }
    val tinyNodeByKindPos = IntArray(VISUAL_KIND_COUNT)
    val tinyHubByKindBuf = Array(VISUAL_KIND_COUNT) { FloatArray(256) }
    val tinyHubByKindPos = IntArray(VISUAL_KIND_COUNT)
    val placedLabelX = FloatArray(48)
    val placedLabelY = FloatArray(48)
    val hexPath = AndroidPath()
    val hullPath = AndroidPath()
    val edgePath = AndroidPath()
    val arrowPath = AndroidPath()
    val dstRect = RectF()

    fun ensureGridCap(needed: Int) {
        if (gridBuf.size < needed) gridBuf = FloatArray(needed.coerceAtLeast(gridBuf.size * 2))
    }

    fun ensureBaseEdgeCap(needed: Int) {
        if (baseEdgeBuf.size < needed) baseEdgeBuf = FloatArray(needed.coerceAtLeast(baseEdgeBuf.size * 2))
    }

    fun ensureSimilarEdgeCap(needed: Int) {
        if (similarEdgeBuf.size < needed) similarEdgeBuf = FloatArray(needed.coerceAtLeast(similarEdgeBuf.size * 2))
    }

    fun pushTinyNode(kindIdx: Int, x: Float, y: Float) {
        val pos = tinyNodeByKindPos[kindIdx]
        var buf = tinyNodeByKindBuf[kindIdx]
        if (pos + 2 > buf.size) {
            buf = buf.copyOf(buf.size * 2)
            tinyNodeByKindBuf[kindIdx] = buf
        }
        buf[pos] = x
        buf[pos + 1] = y
        tinyNodeByKindPos[kindIdx] = pos + 2
    }

    fun pushTinyHub(kindIdx: Int, x: Float, y: Float) {
        val pos = tinyHubByKindPos[kindIdx]
        var buf = tinyHubByKindBuf[kindIdx]
        if (pos + 2 > buf.size) {
            buf = buf.copyOf(buf.size * 2)
            tinyHubByKindBuf[kindIdx] = buf
        }
        buf[pos] = x
        buf[pos + 1] = y
        tinyHubByKindPos[kindIdx] = pos + 2
    }
}

internal fun cropCircularBitmap(src: Bitmap): Bitmap {
    val size = min(src.width, src.height).coerceAtLeast(1)
    val out = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
    val canvas = AndroidCanvas(out)
    val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    val r = size * 0.5f
    canvas.drawCircle(r, r, r, paint)
    paint.xfermode = PorterDuffXfermode(PorterDuff.Mode.SRC_IN)
    val srcLeft = (src.width - size) / 2
    val srcTop = (src.height - size) / 2
    val srcRect = AndroidRect(srcLeft, srcTop, srcLeft + size, srcTop + size)
    val dstRect = AndroidRect(0, 0, size, size)
    canvas.drawBitmap(src, srcRect, dstRect, paint)
    if (src !== out) src.recycle()
    return out
}

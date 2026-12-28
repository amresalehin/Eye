package com.amresalehin.emregallery.gallery.viewer

import android.content.Context
import android.graphics.ImageDecoder
import android.graphics.drawable.Animatable
import android.graphics.drawable.AnimatedImageDrawable
import android.graphics.drawable.Drawable
import android.net.Uri
import android.os.Build
import android.widget.ImageView
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import coil.Coil
import coil.request.SuccessResult
import com.amresalehin.emregallery.core.media.MediaClassifier
import com.amresalehin.emregallery.core.catalog.MediaItem
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import java.io.File
import java.util.Locale
import com.amresalehin.emregallery.core.media.ThumbnailUtils

/**
 * Returns true when the fullscreen viewer should route this item through [ViewerGifPlayer].
 * Covers all standard GIF items as well as non-video `.gif` files whose MediaStore MIME
 * type may be missing or inaccurate, without altering [MediaClassifier.isGif].
 */
internal fun shouldUseAnimatedViewer(item: MediaItem): Boolean {
    if (item.isVideo) return false
    val mime = item.mimeType
        ?.substringBefore(';')
        ?.trim()
        ?.lowercase(Locale.ROOT)
        .orEmpty()
    if (mime.startsWith("video/") || mime.startsWith("audio/")) return false
    if (MediaClassifier.isGif(item)) return true
    val cleanName = item.name.trim().substringBefore('?').substringBefore('#')
    return cleanName.endsWith(".gif", ignoreCase = true)
}

/**
 * Dedicated animated GIF surface for [ViewerScreen].
 *
 * Hosts the decoded [AnimatedImageDrawable] / [coil.drawable.MovieDrawable] inside a native
 * [ImageView] so Android's Drawable.Callback and RenderThread animation loop stay attached
 * reliably inside HorizontalPager and Compose graphicsLayer transforms.
 */
@Composable
internal fun ViewerGifPlayer(
    uri: String,
    contentDescription: String,
    isCurrentPage: Boolean,
    onIntrinsicSize: (width: Int, height: Int) -> Unit,
    onPlaybackReady: (Boolean) -> Unit,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    var decodedDrawable by remember(uri) { mutableStateOf<Drawable?>(null) }
    var isResumed by remember(lifecycleOwner) {
        mutableStateOf(lifecycleOwner.lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED))
    }

    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, _ ->
            isResumed = lifecycleOwner.lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose {
            lifecycleOwner.lifecycle.removeObserver(observer)
        }
    }

    LaunchedEffect(uri, context) {
        onPlaybackReady(false)
        decodedDrawable = null
        val drawable = withContext(Dispatchers.IO) {
            decodeAnimatedDrawable(context, uri)
        }
        if (drawable != null) {
            val w = drawable.intrinsicWidth
            val h = drawable.intrinsicHeight
            if (w > 0 && h > 0) {
                onIntrinsicSize(w, h)
            }
            decodedDrawable = drawable
        } else {
            onPlaybackReady(false)
        }
    }

    DisposableEffect(decodedDrawable) {
        val drawable = decodedDrawable
        onDispose {
            syncDrawablePlayback(drawable, shouldPlay = false)
        }
    }

    val activeDrawable = decodedDrawable
    if (activeDrawable != null) {
        val shouldPlay = isCurrentPage && isResumed
        AndroidView(
            factory = { ctx ->
                ImageView(ctx).apply {
                    scaleType = ImageView.ScaleType.FIT_CENTER
                    adjustViewBounds = false
                    isClickable = false
                    isFocusable = false
                    isLongClickable = false
                    this.contentDescription = contentDescription
                }
            },
            update = { imageView ->
                imageView.contentDescription = contentDescription
                if (imageView.drawable !== activeDrawable) {
                    syncDrawablePlayback(imageView.drawable, shouldPlay = false)
                    imageView.setImageDrawable(activeDrawable)
                }
                syncDrawablePlayback(activeDrawable, shouldPlay = shouldPlay)
                onPlaybackReady(true)
            },
            onRelease = { imageView ->
                syncDrawablePlayback(imageView.drawable, shouldPlay = false)
                imageView.setImageDrawable(null)
            },
            modifier = modifier
        )
    }
}

private suspend fun decodeAnimatedDrawable(context: Context, uri: String): Drawable? {
    val appContext = context.applicationContext
    val imageLoader = Coil.imageLoader(appContext)

    currentCoroutineContext().ensureActive()

    val parsedUri = Uri.parse(uri)
    val isRemote = parsedUri.scheme.equals("http", ignoreCase = true) ||
        parsedUri.scheme.equals("https", ignoreCase = true)

    // Fast path on API 28+ for local content:// and file:// GIFs: stream directly via platform
    // ImageDecoder with screen-bounded target size, bypassing Coil fetcher/disk-cache overhead.
    var directDrawable: Drawable? = null
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P && !isRemote) {
        directDrawable = try {
            val source = when (parsedUri.scheme) {
                "file" -> parsedUri.path?.let { path ->
                    val file = File(path)
                    if (com.amresalehin.emregallery.gallery.locked.VaultCrypto.isVaultFile(appContext, file) &&
                        com.amresalehin.emregallery.gallery.locked.VaultCrypto.isEncrypted(file)
                    ) {
                        val bytes = com.amresalehin.emregallery.gallery.locked.VaultCrypto.readDecryptedBytesBounded(file)
                        bytes?.let { ImageDecoder.createSource(java.nio.ByteBuffer.wrap(it)) }
                    } else {
                        ImageDecoder.createSource(file)
                    }
                }
                else -> ImageDecoder.createSource(appContext.contentResolver, parsedUri)
            }
            source?.let {
                ImageDecoder.decodeDrawable(it) { decoder, info, _ ->
                    decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
                    decoder.memorySizePolicy = ImageDecoder.MEMORY_POLICY_DEFAULT
                    val metrics = appContext.resources.displayMetrics
                    val maxDim = maxOf(metrics.widthPixels, metrics.heightPixels).coerceIn(1080, 1920)
                    val srcW = info.size.width
                    val srcH = info.size.height
                    if (srcW > maxDim || srcH > maxDim) {
                        val scale = maxDim.toFloat() / maxOf(srcW, srcH).toFloat()
                        decoder.setTargetSize(
                            (srcW * scale).toInt().coerceAtLeast(1),
                            (srcH * scale).toInt().coerceAtLeast(1)
                        )
                    }
                }
            }
        } catch (ce: CancellationException) {
            throw ce
        } catch (_: Throwable) {
            null
        }
        if (directDrawable != null && isAnimatableDrawable(directDrawable)) {
            configureRepeatCount(directDrawable)
            return directDrawable
        }
    }

    currentCoroutineContext().ensureActive()

    // Tier 2: Coil ImageDecoder (for remote/edge cases) or GifDecoder (API < 28) with frame-delay protection.
    val primaryResult = try {
        imageLoader.execute(
            ThumbnailUtils.buildAnimatedDecodeRequest(
                context = appContext,
                uri = uri,
                preferSoftwareGifDecoder = false
            )
        )
    } catch (ce: CancellationException) {
        throw ce
    } catch (_: Throwable) {
        null
    } as? SuccessResult
    val primaryDrawable = primaryResult?.drawable
    if (primaryDrawable != null && isAnimatableDrawable(primaryDrawable)) {
        configureRepeatCount(primaryDrawable)
        return primaryDrawable
    }

    currentCoroutineContext().ensureActive()

    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
        // Tier 3: Software Movie-based GifDecoder fallback for GIFs that Android's ImageDecoder rejects
        // or decodes as a static first frame.
        val softwareResult = try {
            imageLoader.execute(
                ThumbnailUtils.buildAnimatedDecodeRequest(
                    context = appContext,
                    uri = uri,
                    preferSoftwareGifDecoder = true
                )
            )
        } catch (ce: CancellationException) {
            throw ce
        } catch (_: Throwable) {
            null
        } as? SuccessResult
        val softwareDrawable = softwareResult?.drawable
        if (softwareDrawable != null && isAnimatableDrawable(softwareDrawable)) {
            return softwareDrawable
        }
        return softwareDrawable ?: directDrawable ?: primaryDrawable
    }

    return primaryDrawable ?: directDrawable
}

private fun isAnimatableDrawable(drawable: Drawable?): Boolean = drawable is Animatable

private fun configureRepeatCount(drawable: Drawable) {
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P && drawable is AnimatedImageDrawable) {
        drawable.repeatCount = AnimatedImageDrawable.REPEAT_INFINITE
    }
}

private fun syncDrawablePlayback(drawable: Drawable?, shouldPlay: Boolean) {
    if (drawable == null) return
    if (shouldPlay) {
        drawable.setVisible(true, false)
        if (drawable is Animatable && !drawable.isRunning) {
            drawable.start()
        }
    } else {
        if (drawable is Animatable && drawable.isRunning) {
            drawable.stop()
        }
    }
}

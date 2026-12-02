package com.amresalehin.emregallery

import android.app.Application
import android.content.Context
import coil.Coil
import coil.ImageLoader
import coil.decode.VideoFrameDecoder
import coil.decode.SvgDecoder
import coil.disk.DiskCache
import coil.memory.MemoryCache
import com.amresalehin.emregallery.data.MediaStoreThumbnailFetcher
import com.amresalehin.emregallery.data.OkHttpDownloader
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import java.io.File

class GalleryApplication : Application() {

    override fun onCreate() {
        super.onCreate()
        // Read the two startup flags before any heavier work so the first
        // activity frame can paint the saved theme without waiting on DataStore.
        LaunchState.warm(this)
        val activityManager = getSystemService(Context.ACTIVITY_SERVICE) as? android.app.ActivityManager
        val isLowRam = activityManager?.isLowRamDevice ?: false

        // Keep enough decoded thumbnails resident for smooth back-and-forth gallery scrolling.
        // Low-RAM devices retain a smaller safety budget; Android memory callbacks trim this cache.
        val cachePercent = if (isLowRam) 0.30 else 0.45

        // Let Coil use the shared dispatchers so visible thumbnail requests are not held behind
        // an unnecessarily small decoder pool. Speculative prefetch is bounded separately.
        val imageIoDispatcher = Dispatchers.IO
        val imageComputeDispatcher = Dispatchers.Default

        val imageLoader = ImageLoader.Builder(this)
            .okHttpClient { OkHttpDownloader.client }
            .fetcherDispatcher(imageIoDispatcher)
            .decoderDispatcher(imageComputeDispatcher)
            .memoryCache {
                MemoryCache.Builder(this)
                    .maxSizePercent(cachePercent)
                    .strongReferencesEnabled(true)
                    .build()
            }
            .diskCache {
                DiskCache.Builder()
                    .directory(File(cacheDir, "image_cache"))
                    .maxSizeBytes(1073741824L) // 1GB disk cache
                    .build()
            }
            .components {
                add(MediaStoreThumbnailFetcher.Factory(this@GalleryApplication))
                add(VideoFrameDecoder.Factory())
                add(SvgDecoder.Factory())
            }
            .bitmapConfig(if (isLowRam) android.graphics.Bitmap.Config.RGB_565 else android.graphics.Bitmap.Config.ARGB_8888)
            .allowRgb565(true)
            .allowHardware(true)
            // Grid requests already disable crossfade. A loader-wide fade makes every
            // other list thumbnail animate its alpha while the user is scrolling.
            .crossfade(false)
            .respectCacheHeaders(false)
            .build()
        Coil.setImageLoader(imageLoader)

        // Deterministic registration of both face recognition engines
        com.amresalehin.emregallery.face.FaceEngineRegistry.register(com.amresalehin.emregallery.face.BuffaloLFaceEngineFactory)
        com.amresalehin.emregallery.face.FaceEngineRegistry.register(com.amresalehin.emregallery.face.EnteFaceEngineFactory)
        // Warm the shared native video engine off the main thread. This keeps app launch
        // responsive while allowing the first video to avoid native VLC module discovery.
        CoroutineScope(SupervisorJob() + Dispatchers.IO).launch {
            com.amresalehin.emregallery.ui.SharedLibVlcEngine.warmUp(this@GalleryApplication)
        }

        // Restore face coordinator state and download history off the startup main thread.
        CoroutineScope(SupervisorJob() + Dispatchers.IO).launch {
            com.amresalehin.emregallery.face.FaceProcessingCoordinator.init(this@GalleryApplication)
            com.amresalehin.emregallery.data.DownloadActivityManager.initialize(this@GalleryApplication)
        }

    }


    /**
     * Emre never limits itself when Android is not limiting it.
     * When Android signals genuine memory constraints via onTrimMemory,
     * memory caches are trimmed or cleared according to severity.
     */
    override fun onTrimMemory(level: Int) {
        super.onTrimMemory(level)
        runCatching {
            val coilCache = Coil.imageLoader(this).memoryCache
            when {
                level >= TRIM_MEMORY_MODERATE || level == TRIM_MEMORY_RUNNING_CRITICAL -> {
                    coilCache?.clear()
                    com.amresalehin.emregallery.face.FaceThumbnailHelper.clearCache()
                    if (level >= TRIM_MEMORY_COMPLETE || level == TRIM_MEMORY_RUNNING_CRITICAL) {
                        com.amresalehin.emregallery.ai.LocalLlamaVlmEngine.unloadAsync()
                    }
                }
                level >= TRIM_MEMORY_UI_HIDDEN || level >= TRIM_MEMORY_RUNNING_LOW -> {
                    coilCache?.trimMemory(level)
                    com.amresalehin.emregallery.face.FaceThumbnailHelper.trimMemory(level)
                }
            }
        }
    }

    override fun onLowMemory() {
        super.onLowMemory()
        runCatching {
            Coil.imageLoader(this).memoryCache?.clear()
            com.amresalehin.emregallery.face.FaceThumbnailHelper.clearCache()
            com.amresalehin.emregallery.ai.LocalLlamaVlmEngine.unloadAsync()
        }
    }
}


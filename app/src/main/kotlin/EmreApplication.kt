package com.amresalehin.emregallery

import android.app.Application
import android.content.Context
import coil.Coil
import coil.ImageLoader
import coil.decode.VideoFrameDecoder
import coil.decode.SvgDecoder
import coil.decode.GifDecoder
import coil.decode.ImageDecoderDecoder
import coil.disk.DiskCache
import coil.memory.MemoryCache
import com.amresalehin.emregallery.core.media.MediaStoreThumbnailFetcher
import com.amresalehin.emregallery.core.storage.OkHttpDownloader
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import java.io.File
import java.util.concurrent.atomic.AtomicBoolean

class EmreApplication : Application() {

    private val deferredWarmupsStarted = AtomicBoolean(false)
    private val deferredStartupScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    /**
     * Resolve the saved in-app appearance before Android creates MainActivity's
     * starting window. This makes values/values-night (including the splash
     * background) follow the app's persisted theme instead of the device theme.
     * The System option deliberately leaves the configuration untouched.
     */
    override fun attachBaseContext(base: Context) {
        if (com.arjun.gander.GanderRuntime.isIsolatedProcess()) {
            super.attachBaseContext(base)
            return
        }
        val savedTheme = runCatching {
            base.getSharedPreferences(LaunchState.PREFS_NAME, Context.MODE_PRIVATE)
                .getString("theme", "system")
        }.getOrNull()
        val nightMode = when (savedTheme) {
            "dark" -> android.content.res.Configuration.UI_MODE_NIGHT_YES
            "light" -> android.content.res.Configuration.UI_MODE_NIGHT_NO
            else -> null
        }
        if (nightMode == null) {
            super.attachBaseContext(base)
            return
        }

        val configuration = android.content.res.Configuration(base.resources.configuration)
        configuration.uiMode = (configuration.uiMode and android.content.res.Configuration.UI_MODE_NIGHT_MASK.inv()) or nightMode
        super.attachBaseContext(base.createConfigurationContext(configuration))
    }

    @OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
    override fun onCreate() {
        super.onCreate()
        // Gander's isolated PDF renderer services spawn inside an isolatedProcess with no
        // data directory or storage access; skip all host app initialization there.
        if (com.arjun.gander.GanderRuntime.isIsolatedProcess()) return
        // Warm the tiny SharedPreferences snapshot before DataStore and image work.
        LaunchState.warm(this)
        // Register notification channels upfront so Android Settings and workers share consistent channels.
        AppNotifications.ensureChannels(this)
        // Clear any stale KEY_RUNNING=true persisted before a prior process death.
        IndexingForegroundService.clearStaleRunningState(this)
        // Restore any persisted Google Maps Timeline session in the background.
        com.amresalehin.emregallery.gallery.map.TimelineImportManager.ensureRestored(this)
        val activityManager = getSystemService(Context.ACTIVITY_SERVICE) as? android.app.ActivityManager
        val isLowRam = activityManager?.isLowRamDevice ?: false

        // Keep a deliberately small decoded-image working set. Grid thumbnails are only
        // 420px bounded and can be re-decoded quickly from PreparedThumbnailCache on disk;
        // full-resolution viewer images are READ_ONLY in the memory cache (see ThumbnailUtils).
        // Avoid reserving a large fraction of the app heap for images on large libraries.
        val cachePercent = if (isLowRam) 0.18 else 0.30

        // MediaStoreThumbnailFetcher runs ImageDecoder and MediaStore IPC on fetcherDispatcher.
        // Keep parallelism bounded to <= cpuCores so concurrent decodes never saturate all
        // cores and starve the Main thread or RenderThread during scrolling.
        val cpuCores = Runtime.getRuntime().availableProcessors().coerceAtLeast(4)
        val imageIoDispatcher = Dispatchers.IO.limitedParallelism(if (isLowRam) 4 else cpuCores.coerceIn(4, 8))
        val imageComputeDispatcher = Dispatchers.Default.limitedParallelism(if (isLowRam) 2 else (cpuCores / 2).coerceIn(2, 4))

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
                    .maxSizePercent(0.02)
                    .minimumMaxSizeBytes(10L * 1024 * 1024)
                    .maximumMaxSizeBytes(if (isLowRam) 128L * 1024 * 1024 else 256L * 1024 * 1024)
                    .build()
            }
            .components {
                add(com.amresalehin.emregallery.people.data.FaceThumbnailKeyer())
                add(com.amresalehin.emregallery.people.data.FaceThumbnailFetcher.Factory(this@EmreApplication))
                add(com.amresalehin.emregallery.files.explorer.FilePreviewKeyer())
                add(com.amresalehin.emregallery.files.explorer.FileExplorerThumbnailFetcher.Factory(this@EmreApplication))
                add(com.amresalehin.emregallery.core.storage.VaultMediaFetcher.Factory(this@EmreApplication))
                add(MediaStoreThumbnailFetcher.Factory(this@EmreApplication))
                add(VideoFrameDecoder.Factory())
                add(SvgDecoder.Factory())
                if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.P) {
                    add(ImageDecoderDecoder.Factory(enforceMinimumFrameDelay = true))
                } else {
                    add(GifDecoder.Factory(enforceMinimumFrameDelay = true))
                }
            }
            .apply {
                // Keep Coil's default HARDWARE bitmapConfig on API 26+ (unless low-RAM) so
                // MediaStoreThumbnailFetcher receives Bitmap.Config.HARDWARE and decodes directly
                // into hardware buffers instead of software ARGB_8888 + GPU upload copy.
                if (isLowRam) {
                    bitmapConfig(android.graphics.Bitmap.Config.RGB_565)
                } else if (android.os.Build.VERSION.SDK_INT < android.os.Build.VERSION_CODES.O) {
                    bitmapConfig(android.graphics.Bitmap.Config.ARGB_8888)
                }
            }
            .allowRgb565(true)
            .allowHardware(true)
            .crossfade(false)
            .respectCacheHeaders(false)
            .build()
        Coil.setImageLoader(imageLoader)

        // Deterministic registration of both face recognition engines
        com.amresalehin.emregallery.people.engine.FaceEngineRegistry.register(com.amresalehin.emregallery.people.engine.YoloFaceEngineFactory)
        com.amresalehin.emregallery.people.engine.FaceEngineRegistry.register(com.amresalehin.emregallery.people.engine.BuffaloLFaceEngineFactory)
        com.amresalehin.emregallery.people.engine.FaceEngineRegistry.activeId = com.amresalehin.emregallery.people.data.FaceRecognitionSettings.getActiveEngine(this)


    }


    /**
     * Start nonessential engines, people-cache work, and maintenance only after the user
     * has completed onboarding and granted the permissions required by the gallery.
     * The atomic guard keeps lifecycle resumes from scheduling duplicate work.
     */
    fun startDeferredWarmups() {
        if (!deferredWarmupsStarted.compareAndSet(false, true)) return

        deferredStartupScope.launch {
            kotlinx.coroutines.delay(250L)
            com.amresalehin.emregallery.core.ui.UiResponsivenessCoordinator.awaitUiIdle()
            com.amresalehin.emregallery.people.engine.FaceProcessingCoordinator.init(this@EmreApplication)
            com.amresalehin.emregallery.people.data.FaceClusterStore.getInstance(this@EmreApplication)
                .prewarmActivePeopleCache(this@EmreApplication)
        }

        deferredStartupScope.launch {
            kotlinx.coroutines.delay(900L)
            com.amresalehin.emregallery.core.ui.UiResponsivenessCoordinator.awaitUiIdle()
            launch {
                com.amresalehin.emregallery.core.ui.UiResponsivenessCoordinator.awaitUiIdle()
                com.amresalehin.emregallery.gallery.viewer.SharedLibVlcEngine.warmUp(this@EmreApplication)
            }
            launch {
                com.amresalehin.emregallery.core.ui.UiResponsivenessCoordinator.awaitUiIdle()
                com.amresalehin.emregallery.core.storage.AppStorageCleanupManager.pruneWebViewCachesIfOverBudget(this@EmreApplication)
                com.arjun.gander.GanderRuntime.warmUpWebView(this@EmreApplication)
            }
            launch {
                com.amresalehin.emregallery.core.ui.UiResponsivenessCoordinator.awaitUiIdle()
                com.amresalehin.emregallery.browser.adblock.AdBlockEngine.initialize(this@EmreApplication)
            }
            launch {
                com.amresalehin.emregallery.core.ui.UiResponsivenessCoordinator.awaitUiIdle()
                com.amresalehin.emregallery.files.explorer.FileExplorerEngine.prewarmPersistentIndex(this@EmreApplication)
            }
            launch {
                com.amresalehin.emregallery.core.ui.UiResponsivenessCoordinator.awaitUiIdle()
                com.amresalehin.emregallery.core.storage.AppStorageCleanupManager.configureBoundedMapTileCache(this@EmreApplication)
                com.amresalehin.emregallery.browser.downloader.DownloadActivityManager.initialize(this@EmreApplication)
                com.amresalehin.emregallery.browser.downloader.DownloadActivityManager.pruneOrphanedMediaThumbnails(this@EmreApplication)
                com.amresalehin.emregallery.browser.web.BrowserBlobCaptureStore.pruneUnusedCaptures(this@EmreApplication)
                com.amresalehin.emregallery.core.storage.VaultCrypto.pruneTempFiles(this@EmreApplication)
                com.amresalehin.emregallery.core.storage.AppStorageCleanupManager.pruneCrashOrphanedTempFiles(this@EmreApplication)
            }
            runCatching {
                val prefs = com.amresalehin.emregallery.core.preferences.PreferencesRepository.getInstance(this@EmreApplication)
                val enabled = prefs.ocrAutoIndexEnabled.first()
                com.amresalehin.emregallery.intelligence.ocr.OcrBackgroundScheduler.syncSchedule(
                    context = this@EmreApplication,
                    enabled = enabled,
                    enqueueCatchUp = false
                )
            }
            runCatching {
                com.amresalehin.emregallery.studio.batchorganizer.BatchWorkflowScheduler.syncAll(this@EmreApplication)
            }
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
                    com.amresalehin.emregallery.people.data.FaceThumbnailFetcher.clearMetadataCache()
                    com.amresalehin.emregallery.intelligence.semantic.SemanticEmbeddingStore.trimCacheIfInitialized()
                    com.amresalehin.emregallery.intelligence.semantic.MediaKnowledgeStore.trimCacheIfInitialized()
                    com.amresalehin.emregallery.files.explorer.FileExplorerEngine.trimMemoryCache()
                    if (level >= TRIM_MEMORY_COMPLETE || level == TRIM_MEMORY_RUNNING_CRITICAL) {
                        CoroutineScope(Dispatchers.IO).launch {
                            runCatching { com.amresalehin.emregallery.intelligence.semantic.ClipOnnxEngine.closeAll() }
                            runCatching { com.amresalehin.emregallery.intelligence.semantic.MediaKnowledgeEmbedder.close() }
                            runCatching { com.amresalehin.emregallery.intelligence.ocr.vlm.LlamaCppBridge.release() }
                            runCatching { com.amresalehin.emregallery.studio.video.VideoOnnxCutoutEngine.close() }
                        }
                    }
                }
                level >= TRIM_MEMORY_UI_HIDDEN || level >= TRIM_MEMORY_RUNNING_LOW -> {
                    coilCache?.trimMemory(level)
                    com.amresalehin.emregallery.people.data.FaceThumbnailFetcher.trimMemory(level)
                }
            }
        }
    }

    override fun onLowMemory() {
        super.onLowMemory()
        runCatching {
            Coil.imageLoader(this).memoryCache?.clear()
            com.amresalehin.emregallery.people.data.FaceThumbnailFetcher.clearMetadataCache()
            com.amresalehin.emregallery.intelligence.semantic.SemanticEmbeddingStore.trimCacheIfInitialized()
            com.amresalehin.emregallery.intelligence.semantic.MediaKnowledgeStore.trimCacheIfInitialized()
            CoroutineScope(Dispatchers.IO).launch {
                runCatching { com.amresalehin.emregallery.intelligence.semantic.ClipOnnxEngine.closeAll() }
                runCatching { com.amresalehin.emregallery.intelligence.semantic.MediaKnowledgeEmbedder.close() }
                runCatching { com.amresalehin.emregallery.intelligence.ocr.vlm.LlamaCppBridge.release() }
                runCatching { com.amresalehin.emregallery.studio.video.VideoOnnxCutoutEngine.close() }
            }
        }
    }
}


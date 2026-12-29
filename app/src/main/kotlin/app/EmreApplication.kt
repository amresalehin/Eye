package com.amresalehin.emre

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
import com.amresalehin.emre.core.media.MediaStoreThumbnailFetcher
import com.amresalehin.emre.core.network.OkHttpDownloader
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import java.io.File
import java.util.concurrent.atomic.AtomicBoolean
import com.amresalehin.emre.ai.indexing.service.*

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
        if (com.amresalehin.emre.docviewer.DocViewerRuntime.isIsolatedProcess()) {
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
        // Emre's isolated PDF renderer services spawn inside an isolatedProcess with no
        // data directory or storage access; skip all host app initialization there.
        if (com.amresalehin.emre.docviewer.DocViewerRuntime.isIsolatedProcess()) return
        // Warm the tiny SharedPreferences snapshot before DataStore and image work.
        LaunchState.warm(this)
        // Register notification channels upfront so Android Settings and workers share consistent channels.
        AppNotifications.ensureChannels(this)
        // Clear any stale KEY_RUNNING=true persisted before a prior process death.
        IndexingForegroundService.clearStaleRunningState(this)
        // Restore any persisted Google Maps Timeline session in the background.
        com.amresalehin.emre.gallery.map.TimelineImportManager.ensureRestored(this)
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
                add(com.amresalehin.emre.people.data.FaceThumbnailKeyer())
                add(com.amresalehin.emre.people.data.FaceThumbnailFetcher.Factory(this@EmreApplication))
                add(com.amresalehin.emre.files.explorer.FilePreviewKeyer())
                add(com.amresalehin.emre.files.explorer.FileExplorerThumbnailFetcher.Factory(this@EmreApplication))
                add(com.amresalehin.emre.gallery.locked.VaultMediaFetcher.Factory(this@EmreApplication))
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
        com.amresalehin.emre.people.engine.FaceEngineRegistry.register(com.amresalehin.emre.people.engine.YoloFaceEngineFactory)
        com.amresalehin.emre.people.engine.FaceEngineRegistry.register(com.amresalehin.emre.people.engine.BuffaloLFaceEngineFactory)
        com.amresalehin.emre.people.engine.FaceEngineRegistry.activeId = com.amresalehin.emre.people.data.FaceRecognitionSettings.getActiveEngine(this)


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
            com.amresalehin.emre.core.ui.UiResponsivenessCoordinator.awaitUiIdle()
            com.amresalehin.emre.people.engine.FaceProcessingCoordinator.init(this@EmreApplication)
            com.amresalehin.emre.people.data.FaceClusterStore.getInstance(this@EmreApplication)
                .prewarmActivePeopleCache(this@EmreApplication)
        }

        deferredStartupScope.launch {
            kotlinx.coroutines.delay(900L)
            com.amresalehin.emre.core.ui.UiResponsivenessCoordinator.awaitUiIdle()
            launch {
                com.amresalehin.emre.core.ui.UiResponsivenessCoordinator.awaitUiIdle()
                com.amresalehin.emre.gallery.viewer.SharedLibVlcEngine.warmUp(this@EmreApplication)
            }
            launch {
                com.amresalehin.emre.core.ui.UiResponsivenessCoordinator.awaitUiIdle()
                com.amresalehin.emre.core.storage.AppStorageCleanupManager.pruneWebViewCachesIfOverBudget(this@EmreApplication)
                com.amresalehin.emre.docviewer.DocViewerRuntime.warmUpWebView(this@EmreApplication)
            }
            launch {
                com.amresalehin.emre.core.ui.UiResponsivenessCoordinator.awaitUiIdle()
                com.amresalehin.emre.browser.adblock.AdBlockEngine.initialize(this@EmreApplication)
            }
            launch {
                com.amresalehin.emre.core.ui.UiResponsivenessCoordinator.awaitUiIdle()
                com.amresalehin.emre.files.explorer.FileExplorerEngine.prewarmPersistentIndex(this@EmreApplication)
            }
            launch {
                com.amresalehin.emre.core.ui.UiResponsivenessCoordinator.awaitUiIdle()
                com.amresalehin.emre.core.storage.AppStorageCleanupManager.configureBoundedMapTileCache(this@EmreApplication)
                com.amresalehin.emre.browser.downloader.DownloadActivityManager.initialize(this@EmreApplication)
                com.amresalehin.emre.browser.downloader.DownloadActivityManager.pruneOrphanedMediaThumbnails(this@EmreApplication)
                com.amresalehin.emre.browser.web.BrowserBlobCaptureStore.pruneUnusedCaptures(this@EmreApplication)
                com.amresalehin.emre.gallery.locked.VaultCrypto.pruneTempFiles(this@EmreApplication)
                com.amresalehin.emre.core.storage.AppStorageCleanupManager.pruneCrashOrphanedTempFiles(this@EmreApplication)
            }
            runCatching {
                val prefs = com.amresalehin.emre.core.preferences.PreferencesRepository.getInstance(this@EmreApplication)
                val enabled = prefs.ocrAutoIndexEnabled.first()
                com.amresalehin.emre.ai.ocr.OcrBackgroundScheduler.syncSchedule(
                    context = this@EmreApplication,
                    enabled = enabled,
                    enqueueCatchUp = false
                )
            }
            runCatching {
                com.amresalehin.emre.batchorganizer.BatchWorkflowScheduler.syncAll(this@EmreApplication)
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
                    com.amresalehin.emre.people.data.FaceThumbnailFetcher.clearMetadataCache()
                    com.amresalehin.emre.ai.embeddings.SemanticEmbeddingStore.trimCacheIfInitialized()
                    com.amresalehin.emre.ai.embeddings.MediaKnowledgeStore.trimCacheIfInitialized()
                    com.amresalehin.emre.files.explorer.FileExplorerEngine.trimMemoryCache()
                    if (level >= TRIM_MEMORY_COMPLETE || level == TRIM_MEMORY_RUNNING_CRITICAL) {
                        runCatching { com.amresalehin.emre.ai.documents.UnifiedKnowledgeIndexer.clearFastFingerprintCache() }
                        CoroutineScope(Dispatchers.IO).launch {
                            runCatching { com.amresalehin.emre.ai.embeddings.ClipOnnxEngine.closeAll() }
                            runCatching { com.amresalehin.emre.ai.embeddings.MediaKnowledgeEmbedder.close() }
                            runCatching { com.amresalehin.emre.ai.ocr.PpOcrV5Engine.close() }
                            runCatching { com.amresalehin.emre.ai.ocr.MlKitOcr.close() }
                            runCatching { com.amresalehin.emre.ai.speech.NemoOnnxAsrEngine.close() }
                            runCatching { com.amresalehin.emre.ai.ocr.aireader.LlamaCppBridge.release() }
                            runCatching { com.amresalehin.emre.video.VideoOnnxCutoutEngine.close() }
                        }
                    }
                }
                level >= TRIM_MEMORY_UI_HIDDEN || level >= TRIM_MEMORY_RUNNING_LOW -> {
                    coilCache?.trimMemory(level)
                    com.amresalehin.emre.people.data.FaceThumbnailFetcher.trimMemory(level)
                }
            }
        }
    }

    override fun onLowMemory() {
        super.onLowMemory()
        runCatching {
            Coil.imageLoader(this).memoryCache?.clear()
            com.amresalehin.emre.people.data.FaceThumbnailFetcher.clearMetadataCache()
            com.amresalehin.emre.ai.embeddings.SemanticEmbeddingStore.trimCacheIfInitialized()
            com.amresalehin.emre.ai.embeddings.MediaKnowledgeStore.trimCacheIfInitialized()
            runCatching { com.amresalehin.emre.ai.documents.UnifiedKnowledgeIndexer.clearFastFingerprintCache() }
            CoroutineScope(Dispatchers.IO).launch {
                runCatching { com.amresalehin.emre.ai.embeddings.ClipOnnxEngine.closeAll() }
                runCatching { com.amresalehin.emre.ai.embeddings.MediaKnowledgeEmbedder.close() }
                runCatching { com.amresalehin.emre.ai.ocr.PpOcrV5Engine.close() }
                runCatching { com.amresalehin.emre.ai.ocr.MlKitOcr.close() }
                runCatching { com.amresalehin.emre.ai.speech.NemoOnnxAsrEngine.close() }
                runCatching { com.amresalehin.emre.ai.ocr.aireader.LlamaCppBridge.release() }
                runCatching { com.amresalehin.emre.video.VideoOnnxCutoutEngine.close() }
            }
        }
    }
}


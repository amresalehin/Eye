package com.amresalehin.emregallery.intelligence.indexing

import android.app.Application
import android.content.Context
import android.os.Looper
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.ViewModelStore
import androidx.test.core.app.ApplicationProvider
import com.amresalehin.emregallery.IndexingForegroundService
import com.amresalehin.emregallery.core.catalog.MediaItem
import com.amresalehin.emregallery.intelligence.ocr.OcrLanguageResult
import com.amresalehin.emregallery.intelligence.ocr.OcrResultStatus
import com.amresalehin.emregallery.intelligence.ocr.OcrResultStore
import com.amresalehin.emregallery.intelligence.semantic.SemanticEmbeddingStore
import com.amresalehin.emregallery.intelligence.semantic.SemanticIndexingSettings
import com.amresalehin.emregallery.people.data.FaceClusterStore
import com.amresalehin.emregallery.people.data.FaceRecognitionSettings
import com.amresalehin.emregallery.people.engine.RawFaceDetection
import com.amresalehin.emregallery.people.engine.YoloFaceConstants
import com.amresalehin.emregallery.people.engine.YoloFacePipeline
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class IndexingStatusWiringTest {

    private lateinit var app: Application
    private lateinit var context: Context
    private val viewModelStore = ViewModelStore()
    private val engineId = YoloFaceConstants.ENGINE_ID

    @Before
    fun setUp() {
        app = ApplicationProvider.getApplicationContext()
        context = app
        FaceClusterStore.resetInstanceForRestore()
        OcrResultStore.resetInstanceForRestore()
        SemanticEmbeddingStore.resetInstanceForRestore()
        context.deleteDatabase(FaceClusterStore.DB_NAME)
        context.deleteDatabase("ocr_results.db")
        context.deleteDatabase("emre_semantic_embeddings.db")
        IndexingStatusCountsCache.clear(context)
        FaceRecognitionSettings.setMinGroupFaces(context, engineId, 1)
    }

    @After
    fun tearDown() {
        viewModelStore.clear()
        FaceClusterStore.resetInstanceForRestore()
        OcrResultStore.resetInstanceForRestore()
        SemanticEmbeddingStore.resetInstanceForRestore()
        context.deleteDatabase(FaceClusterStore.DB_NAME)
        context.deleteDatabase("ocr_results.db")
        context.deleteDatabase("emre_semantic_embeddings.db")
        IndexingStatusCountsCache.clear(context)
        FaceRecognitionSettings.setMinGroupFaces(context, engineId, 1)
    }

    private fun createViewModel(): IndexingStatusViewModel {
        val factory = object : ViewModelProvider.Factory {
            @Suppress("UNCHECKED_CAST")
            override fun <T : ViewModel> create(modelClass: Class<T>): T =
                IndexingStatusViewModel(app) as T
        }
        return ViewModelProvider(viewModelStore, factory)[IndexingStatusViewModel::class.java]
    }

    private fun unitVec(x: Float, y: Float, z: Float = 0f): FloatArray =
        YoloFacePipeline.l2Normalize(floatArrayOf(x, y, z, 0f))

    private fun countFaceRows(store: FaceClusterStore, eng: String): Int =
        store.readableDatabase.rawQuery(
            "SELECT COUNT(*) FROM faces WHERE engine_id = ?",
            arrayOf(eng)
        ).use { c -> if (c.moveToFirst()) c.getInt(0) else -1 }

    private fun fakePhoto(id: Long, uri: String): MediaItem = MediaItem(
        id = id,
        uri = uri,
        name = "IMG_$id.jpg",
        mimeType = "image/jpeg",
        dateAddedSeconds = 1700000000L + id,
        dateTakenMillis = (1700000000L + id) * 1000L,
        sizeBytes = 1024L,
        width = 1000,
        height = 1000,
        relativePath = "DCIM/Camera/",
        isVideo = false
    )

    private fun waitUntil(
        timeoutMs: Long = 6000L,
        message: () -> String = { "Condition not met within ${timeoutMs}ms" },
        predicate: () -> Boolean
    ) {
        val deadline = System.currentTimeMillis() + timeoutMs
        while (System.currentTimeMillis() < deadline) {
            Shadows.shadowOf(Looper.getMainLooper()).idle()
            if (predicate()) return
            Thread.sleep(30L)
        }
        Shadows.shadowOf(Looper.getMainLooper()).idle()
        assertTrue(message(), predicate())
    }

    @Test
    fun faceClusterStore_resetClustersOnlyKeepsFacesAndReclusterCleansOrphanPeople() {
        val store = FaceClusterStore.getInstance(context)
        val embA = unitVec(1f, 0f, 0f)
        val embB = unitVec(0f, 1f, 0f)
        val embC = unitVec(0f, 0f, 1f)

        store.replaceFacesForMedia("content://p/1", listOf(RawFaceDetection(0.1f, 0.1f, 0.4f, 0.4f, 0.95f, embedding = embA)), 1000L, engineId)
        store.replaceFacesForMedia("content://p/2", listOf(RawFaceDetection(0.1f, 0.1f, 0.4f, 0.4f, 0.95f, embedding = embA)), 2000L, engineId)
        store.replaceFacesForMedia("content://p/3", listOf(RawFaceDetection(0.1f, 0.1f, 0.4f, 0.4f, 0.95f, embedding = embB)), 3000L, engineId)
        store.replaceFacesForMedia("content://p/4", listOf(RawFaceDetection(0.1f, 0.1f, 0.4f, 0.4f, 0.95f, embedding = embB)), 4000L, engineId)
        store.replaceFacesForMedia("content://p/5", listOf(RawFaceDetection(0.1f, 0.1f, 0.4f, 0.4f, 0.95f, embedding = embC)), 5000L, engineId)
        store.replaceFacesForMedia("content://p/6", listOf(RawFaceDetection(0.1f, 0.1f, 0.4f, 0.4f, 0.95f, embedding = embC)), 6000L, engineId)

        store.reclusterAll(distanceThreshold = 0.05, engineId = engineId)
        assertEquals(3, store.loadVisiblePeopleCached(engineId).size)

        // Reset clusters only: faces remain, people cleared, grouping flagged required
        store.resetClustersOnly(engineId)
        assertEquals(6, countFaceRows(store, engineId))
        assertEquals(6, store.unassignedFaceCount(engineId))
        assertTrue(store.isGroupingRequired(engineId))
        assertTrue(store.loadVisiblePeopleCached(engineId).isEmpty())

        // Recluster back to 3 people, then recluster with loose threshold to collapse into 1 person
        store.reclusterAll(distanceThreshold = 0.05, engineId = engineId)
        assertEquals(3, store.loadVisiblePeopleCached(engineId).size)

        store.reclusterAll(distanceThreshold = 1.5, engineId = engineId)
        val remaining = store.loadVisiblePeopleCached(engineId)
        assertEquals(1, remaining.size)

        // Verify no orphan rows remain in `people` table for this engine
        val peopleRowCount = store.readableDatabase.rawQuery(
            "SELECT COUNT(*) FROM people WHERE engine_id = ?",
            arrayOf(engineId)
        ).use { c -> if (c.moveToFirst()) c.getInt(0) else -1 }
        assertEquals(1, peopleRowCount)
    }

    @Test
    fun faceClusterStore_visiblePeopleCacheRespectsMinGroupFaces() {
        val store = FaceClusterStore.getInstance(context)
        val embA = unitVec(1f, 0f)
        val embB = unitVec(0f, 1f)

        store.replaceFacesForMedia("content://m/1", listOf(RawFaceDetection(0.1f, 0.1f, 0.4f, 0.4f, 0.95f, embedding = embA)), 1000L, engineId)
        store.replaceFacesForMedia("content://m/2", listOf(RawFaceDetection(0.1f, 0.1f, 0.4f, 0.4f, 0.95f, embedding = embA)), 2000L, engineId)
        store.replaceFacesForMedia("content://m/3", listOf(RawFaceDetection(0.1f, 0.1f, 0.4f, 0.4f, 0.95f, embedding = embB)), 3000L, engineId)

        store.reclusterAll(distanceThreshold = 0.1, engineId = engineId)

        FaceRecognitionSettings.setMinGroupFaces(context, engineId, 2)
        val min2 = store.loadVisiblePeopleCached(engineId)
        assertEquals(1, min2.size)
        assertTrue(store.isVisiblePeopleCacheFresh(engineId))

        FaceRecognitionSettings.setMinGroupFaces(context, engineId, 1)
        assertFalse(store.isVisiblePeopleCacheFresh(engineId))

        val min1 = store.loadVisiblePeopleCached(engineId)
        assertEquals(2, min1.size)
        assertTrue(store.isVisiblePeopleCacheFresh(engineId))
    }

    @Test
    fun foregroundService_clearIdleTaskSnapshotClearsPersistedIdleKeys() {
        val prefs = context.getSharedPreferences("indexing_service_state", Context.MODE_PRIVATE)
        prefs.edit()
            .putBoolean("running_${IndexingForegroundService.TASK_OCR}", false)
            .putBoolean("paused_${IndexingForegroundService.TASK_OCR}", false)
            .putInt("processed_${IndexingForegroundService.TASK_OCR}", 42)
            .putInt("total_${IndexingForegroundService.TASK_OCR}", 100)
            .putString("error_${IndexingForegroundService.TASK_OCR}", "Stale error")
            .apply()

        IndexingForegroundService.clearIdleTaskSnapshot(context, IndexingForegroundService.TASK_OCR)

        assertFalse(prefs.contains("processed_${IndexingForegroundService.TASK_OCR}"))
        assertFalse(prefs.contains("total_${IndexingForegroundService.TASK_OCR}"))
        assertFalse(prefs.contains("error_${IndexingForegroundService.TASK_OCR}"))
        assertNull(IndexingForegroundService.taskStates.value[IndexingForegroundService.TASK_OCR])
    }

    @Test
    fun viewModel_realCountsLoadAndClearAndClusterResetWireCleanly() {
        val photos = listOf(
            fakePhoto(1L, "content://media/external/images/media/1"),
            fakePhoto(2L, "content://media/external/images/media/2")
        )

        // Seed OCR store
        val ocrStore = OcrResultStore.get(context)
        photos.forEach { photo ->
            ocrStore.upsert(
                photo.uri,
                listOf(
                    OcrLanguageResult(
                        languageCode = "en",
                        languageName = "English",
                        engine = "mlkit",
                        status = OcrResultStatus.SUCCESS,
                        text = "Hello ${photo.id}"
                    )
                )
            )
        }

        // Seed Semantic store using the active profile's visionModelId
        val semanticProfile = SemanticIndexingSettings.getSelectedProfile(context)
        val semanticStore = SemanticEmbeddingStore.getInstance(context)
        val semEmb = FloatArray(4) { if (it == 0) 1f else 0f }
        photos.forEach { photo ->
            semanticStore.saveEmbedding(photo.uri, semEmb, modelId = semanticProfile.visionModelId)
        }

        // Seed Face store
        val faceStore = FaceClusterStore.getInstance(context)
        val faceEmb = unitVec(1f, 0f)
        photos.forEachIndexed { idx, photo ->
            faceStore.replaceFacesForMedia(
                photo.uri,
                listOf(RawFaceDetection(0.1f, 0.1f, 0.4f, 0.4f, 0.95f, embedding = faceEmb)),
                (idx + 1) * 1000L,
                engineId
            )
        }

        val viewModel = createViewModel()
        viewModel.setMedia(photos, ocrLanguages = setOf("en"))

        waitUntil(message = {
            val s = viewModel.uiState.value
            "Expected real counts (2,2,2,2) but got ocrCached=${s.ocr.cachedCount}, sem=${s.semantic.processed}, faceProc=${s.yoloFaceFinding.processed}, faceDet=${s.yoloFaceFinding.totalDetected}"
        }) {
            val s = viewModel.uiState.value
            s.ocr.cachedCount == 2 &&
                s.semantic.processed == 2 &&
                s.yoloFaceFinding.processed == 2 &&
                s.yoloFaceFinding.totalDetected == 2
        }

        // Cluster faces via ViewModel
        viewModel.runFaceClustering(threshold = 0.50f, engineId = engineId)
        waitUntil(message = { "Expected 1 cluster summary, got ${viewModel.uiState.value.yoloClustering}" }) {
            val c = viewModel.uiState.value.yoloClustering
            !c.isClusteringRunning && c.summaries.size == 1
        }

        // Reset clusters via ViewModel -> clusters cleared, faces kept
        viewModel.resetFaceClusters(engineId)
        waitUntil(message = { "Expected empty summaries after reset, got ${viewModel.uiState.value.yoloClustering}" }) {
            val c = viewModel.uiState.value.yoloClustering
            !c.isClusteringRunning && c.summaries.isEmpty() && countFaceRows(faceStore, engineId) == 2
        }

        // Clear OCR cache via ViewModel
        viewModel.clearOcrCache()
        waitUntil(message = { "Expected 0 OCR cache after clear, got db=${OcrResultStore.get(context).cachedMediaCount()}, ui=${viewModel.uiState.value.ocr.cachedCount}" }) {
            OcrResultStore.get(context).cachedMediaCount() == 0 &&
                viewModel.uiState.value.ocr.cachedCount == 0
        }

        // Clear Semantic embeddings via ViewModel
        viewModel.clearSemanticEmbeddings()
        waitUntil(message = { "Expected 0 semantic embeddings after clear, got db=${semanticStore.getTotalIndexedCount(semanticProfile.visionModelId)}, ui=${viewModel.uiState.value.semantic.processed}" }) {
            semanticStore.getTotalIndexedCount(semanticProfile.visionModelId) == 0 &&
                viewModel.uiState.value.semantic.processed == 0
        }
    }

    @Test
    fun viewModel_runFaceClusteringWithZeroFacesReportsCleanMessage() {
        val viewModel = createViewModel()
        viewModel.runFaceClustering(threshold = 0.50f, engineId = engineId)

        waitUntil(message = { "Expected clean zero-face message, got ${viewModel.uiState.value.yoloClustering}" }) {
            val c = viewModel.uiState.value.yoloClustering
            !c.isClusteringRunning && c.statusMessage == "No detected faces to cluster yet."
        }
    }

    @Test
    fun ocrWiring_tracksFailedCountsVideoScopeAndGlobalClearSync() {
        val photoOk = fakePhoto(10L, "content://media/external/images/media/10")
        val photoFail = fakePhoto(11L, "content://media/external/images/media/11")
        val videoItem = fakePhoto(12L, "content://media/external/video/media/12").copy(
            name = "VID_12.mp4",
            mimeType = "video/mp4",
            relativePath = "Movies/",
            isVideo = true
        )
        val allMedia = listOf(photoOk, photoFail, videoItem)

        com.amresalehin.emregallery.intelligence.ocr.OcrIndexingSettings.setVideoOcrEnabled(context, true)
        val ocrStore = OcrResultStore.get(context)
        ocrStore.upsert(
            photoOk.uri,
            listOf(
                OcrLanguageResult(
                    languageCode = "eng",
                    languageName = "English",
                    engine = "tesseract",
                    status = OcrResultStatus.SUCCESS,
                    text = "Receipt total",
                    modelId = "fast"
                )
            )
        )
        ocrStore.upsert(
            photoFail.uri,
            listOf(
                OcrLanguageResult(
                    languageCode = "eng",
                    languageName = "English",
                    engine = "tesseract",
                    status = OcrResultStatus.FAILED,
                    errorMessage = "Decode failed",
                    modelId = "fast"
                )
            )
        )

        val viewModel = createViewModel()
        viewModel.setMedia(allMedia, ocrLanguages = setOf("eng"), ocrModel = "fast", ocrEngine = "tesseract")

        waitUntil(message = { "Expected ocr(processed=1, failed=1, scoped=3, videos=true), got ${viewModel.uiState.value.ocr}" }) {
            val o = viewModel.uiState.value.ocr
            o.processed == 1 && o.failedCount == 1 && o.scopedTotalPhotos == 3 && o.includeVideos
        }

        // Calling TesseractOcr.clearCachedResults (as OcrSettingsScreen does) clears DB, counts cache, and idle service snapshot
        val prefs = context.getSharedPreferences("indexing_service_state", Context.MODE_PRIVATE)
        prefs.edit().putInt("processed_${IndexingForegroundService.TASK_OCR}", 1).apply()

        com.amresalehin.emregallery.intelligence.ocr.TesseractOcr.clearCachedResults(context)

        assertFalse(prefs.contains("processed_${IndexingForegroundService.TASK_OCR}"))
        waitUntil(message = { "Expected ocr reset to 0 after global clear, got ${viewModel.uiState.value.ocr}" }) {
            val o = viewModel.uiState.value.ocr
            o.processed == 0 && o.failedCount == 0 && o.cachedCount == 0
        }
    }

    @Test
    fun knowledgeWiring_folderAndTuningChangesInvalidateCountCacheAndReplaceFolders() {
        val baseDir = java.io.File(context.cacheDir, "kb_wiring_test_${System.nanoTime()}").apply { mkdirs() }
        val vaultDir = java.io.File(baseDir, "vault").apply { mkdirs() }
        val folderA = java.io.File(baseDir, "folderA").apply { mkdirs() }
        val folderB = java.io.File(baseDir, "folderB").apply { mkdirs() }
        java.io.File(folderA, "alpha.md").writeText("# Alpha\nKnowledge note")
        java.io.File(folderA, "beta.md").writeText("# Beta\nSecond note")
        java.io.File(folderB, "gamma.txt").writeText("Gamma text file")

        try {
            com.amresalehin.emregallery.pkm.vault.KnowledgeVaultManager.setCustomVaultRoot(context, vaultDir.absolutePath)
            com.amresalehin.emregallery.pkm.vault.KnowledgeVaultManager.setFullStorageIndexingEnabled(context, false)
            com.amresalehin.emregallery.pkm.vault.KnowledgeVaultManager.replaceIndexedFolders(context, listOf(folderA.absolutePath))

            // Populate 15s count cache with folderA (2 files)
            assertEquals(2, com.amresalehin.emregallery.pkm.vault.UnifiedKnowledgeIndexer.countAllKnowledgeFiles(context))

            // Switching to folderB via replaceIndexedFolders must drop folderA and invalidate cache immediately
            com.amresalehin.emregallery.pkm.vault.KnowledgeVaultManager.replaceIndexedFolders(context, listOf(folderB.absolutePath))
            val activeFolders = com.amresalehin.emregallery.pkm.vault.KnowledgeVaultManager.getIndexedFolders(context)
            assertEquals(listOf(folderB.absolutePath), activeFolders.map { it.absolutePath })
            assertEquals(1, com.amresalehin.emregallery.pkm.vault.UnifiedKnowledgeIndexer.countAllKnowledgeFiles(context))

            // Narrowing extensions to .md must immediately invalidate count cache to 0
            com.amresalehin.emregallery.pkm.vault.KnowledgeIndexingSettings.saveIndexingTuning(
                context = context,
                maxFileSizeMb = 8,
                maxChunksPerFile = 24,
                maxFilesPerPass = 100,
                extraExcludedFoldersRaw = "",
                extensionsRaw = "md"
            )
            assertEquals(0, com.amresalehin.emregallery.pkm.vault.UnifiedKnowledgeIndexer.countAllKnowledgeFiles(context))

            // Resetting tuning must immediately restore .txt count to 1
            com.amresalehin.emregallery.pkm.vault.KnowledgeIndexingSettings.resetIndexingTuning(context)
            assertEquals(1, com.amresalehin.emregallery.pkm.vault.UnifiedKnowledgeIndexer.countAllKnowledgeFiles(context))
        } finally {
            com.amresalehin.emregallery.pkm.vault.KnowledgeIndexingSettings.resetIndexingTuning(context)
            com.amresalehin.emregallery.pkm.vault.KnowledgeVaultManager.setCustomVaultRoot(context, null)
            com.amresalehin.emregallery.pkm.vault.KnowledgeVaultManager.setFullStorageIndexingEnabled(context, true)
            baseDir.deleteRecursively()
        }
    }

    @Test
    fun knowledgeWiring_clearKnowledgeIndexRemovesOnlyKnowledgeDocsAndClearsSnapshot() {
        val profile = SemanticIndexingSettings.getSelectedProfile(context)
        val modelId = profile.knowledgeModelId
        val store = com.amresalehin.emregallery.intelligence.semantic.MediaKnowledgeStore.getInstance(context)
        store.clearForModel(modelId)

        val photoUri = "content://media/external/images/media/901"
        val fileUri = "file:///storage/emulated/0/Documents/spec.md"
        val noteUri = "note:///data/user/0/vault/daily.md"
        val failedFileUri = "file:///storage/emulated/0/Documents/broken.pdf"
        val vec = listOf(floatArrayOf(0.5f, 0.5f, 0.5f, 0.5f))

        fun fakeDoc(uri: String, text: String) = com.amresalehin.emregallery.intelligence.semantic.MediaKnowledgeDocument(
            mediaUri = uri,
            fullText = text,
            chunks = listOf(text),
            contentHash = "hash_$uri"
        )

        store.saveDocumentWithEmbeddings(fakeDoc(photoUri, "Sunset photo caption"), vec, modelId)
        store.saveDocumentWithEmbeddings(fakeDoc(fileUri, "Architecture spec"), vec, modelId)
        store.saveDocumentWithEmbeddings(fakeDoc(noteUri, "Daily study notes"), vec, modelId)
        store.recordFailure(failedFileUri, modelId, contentHash = "fail_hash", reason = "Embedding failed")

        val prefs = context.getSharedPreferences("indexing_service_state", Context.MODE_PRIVATE)
        prefs.edit().putInt("processed_${IndexingForegroundService.TASK_KNOWLEDGE}", 2).apply()

        val cleared = com.amresalehin.emregallery.pkm.vault.UnifiedKnowledgeIndexer.clearKnowledgeIndex(context, modelId)

        assertEquals(3, cleared)
        val remainingIndexed = store.getIndexedHashes(modelId)
        val remainingFailed = store.getFailedHashes(modelId)
        assertTrue(photoUri in remainingIndexed)
        assertFalse(fileUri in remainingIndexed)
        assertFalse(noteUri in remainingIndexed)
        assertFalse(failedFileUri in remainingFailed)
        assertFalse(prefs.contains("processed_${IndexingForegroundService.TASK_KNOWLEDGE}"))
    }

    @Test
    fun foregroundService_cancelClearsPendingUnfinishedAndAutoTasksImmediately() {
        IndexingForegroundService.markTaskUnfinished(context, IndexingForegroundService.TASK_OCR, true)
        IndexingForegroundService.markTaskUnfinished(context, IndexingForegroundService.TASK_FACE, true)
        IndexingForegroundService.savePendingResumeTasks(
            context,
            listOf(IndexingForegroundService.TASK_OCR, IndexingForegroundService.TASK_FACE)
        )
        IndexingForegroundService.markAutoTask(context, IndexingForegroundService.TASK_OCR, true)
        IndexingForegroundService.markAutoTask(context, IndexingForegroundService.TASK_FACE, true)

        assertTrue(IndexingForegroundService.TASK_OCR in IndexingForegroundService.getUnfinishedAndPendingTasks(context))
        assertTrue(IndexingForegroundService.TASK_FACE in IndexingForegroundService.getUnfinishedAndPendingTasks(context))

        // Cancelling a single task must immediately remove only that task from unfinished & pending resume
        IndexingForegroundService.cancel(context, IndexingForegroundService.TASK_OCR)
        val afterSingleCancel = IndexingForegroundService.getUnfinishedAndPendingTasks(context)
        assertFalse(IndexingForegroundService.TASK_OCR in afterSingleCancel)
        assertTrue(IndexingForegroundService.TASK_FACE in afterSingleCancel)

        // Cancelling all tasks (task = null) must wipe all remaining unfinished & pending resume entries
        IndexingForegroundService.cancel(context, null)
        assertTrue(IndexingForegroundService.getUnfinishedAndPendingTasks(context).isEmpty())
    }

    @Test
    fun foregroundService_clearIdleTaskSnapshotClearsFailedAndLegacyKeys() {
        val prefs = context.getSharedPreferences(IndexingForegroundService.STATE_PREFS, Context.MODE_PRIVATE)
        prefs.edit()
            .putString(IndexingForegroundService.KEY_TASK, IndexingForegroundService.TASK_OCR)
            .putBoolean(IndexingForegroundService.KEY_RUNNING, true)
            .putInt(IndexingForegroundService.KEY_PROCESSED, 12)
            .putInt(IndexingForegroundService.KEY_FAILED, 3)
            .putInt("processed_${IndexingForegroundService.TASK_OCR}", 12)
            .putInt("failed_${IndexingForegroundService.TASK_OCR}", 3)
            .apply()

        IndexingForegroundService.clearIdleTaskSnapshot(context, IndexingForegroundService.TASK_OCR)

        assertFalse(prefs.contains("processed_${IndexingForegroundService.TASK_OCR}"))
        assertFalse(prefs.contains("failed_${IndexingForegroundService.TASK_OCR}"))
        assertFalse(prefs.getBoolean(IndexingForegroundService.KEY_RUNNING, true))
        assertEquals(0, prefs.getInt(IndexingForegroundService.KEY_PROCESSED, -1))
        assertEquals(0, prefs.getInt(IndexingForegroundService.KEY_FAILED, -1))
    }
}

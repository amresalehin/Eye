package com.amresalehin.emre.ai.indexing.service

import android.content.Intent
import com.amresalehin.emre.ai.indexing.runners.PhotoAnalysisIndexingRunner
import com.amresalehin.emre.ai.indexing.runners.BookmarkIndexingRunner
import com.amresalehin.emre.ai.indexing.runners.FaceIndexingRunner
import com.amresalehin.emre.ai.indexing.runners.KnowledgeIndexingRunner
import com.amresalehin.emre.ai.indexing.runners.LocationIndexingRunner
import com.amresalehin.emre.ai.indexing.runners.OcrEnrichIndexingRunner
import com.amresalehin.emre.ai.indexing.runners.OcrIndexingRunner
import com.amresalehin.emre.ai.indexing.runners.SemanticIndexingRunner
import com.amresalehin.emre.ai.indexing.runners.SpeechIndexingRunner
import com.amresalehin.emre.ai.indexing.runners.ConnectionsIndexingRunner
import com.amresalehin.emre.ai.indexing.service.IndexingRunnerContext
import com.amresalehin.emre.ai.ocr.MlKitLanguage
import com.amresalehin.emre.people.engine.YoloFaceConstants

/**
 * Owns the lazy indexing pipeline runners and maps service Intent actions to task keys and execution.
 */
internal class IndexingServiceTaskExecutor(
    private val runnerContext: IndexingRunnerContext
) {
    private val ocrRunner by lazy { OcrIndexingRunner(runnerContext) }
    private val ocrEnrichRunner by lazy { OcrEnrichIndexingRunner(runnerContext) }
    private val faceRunner by lazy { FaceIndexingRunner(runnerContext) }
    private val locationRunner by lazy { LocationIndexingRunner(runnerContext) }
    private val bookmarkRunner by lazy { BookmarkIndexingRunner(runnerContext) }
    private val aiVisionRunner by lazy { PhotoAnalysisIndexingRunner(runnerContext) }
    private val speechRunner by lazy { SpeechIndexingRunner(runnerContext) }
    private val visualGraphRunner by lazy { ConnectionsIndexingRunner(runnerContext) }
    private val knowledgeRunner by lazy { KnowledgeIndexingRunner(runnerContext) }
    private val semanticRunner by lazy { SemanticIndexingRunner(runnerContext) }

    suspend fun executeTaskAction(action: String, intent: Intent): String? = when (action) {
        IndexingServiceCommandDispatcher.ACTION_START_OCR -> ocrRunner.run(
            languages = intent.getStringArrayListExtra(IndexingServiceCommandDispatcher.EXTRA_LANGUAGES)?.ifEmpty { arrayListOf("eng") } ?: arrayListOf("eng"),
            mlKitLanguages = intent.getStringArrayListExtra(IndexingServiceCommandDispatcher.EXTRA_MLKIT_LANGUAGES)
                ?.ifEmpty { arrayListOf(MlKitLanguage.LATIN.code) }
                ?: arrayListOf(MlKitLanguage.LATIN.code),
            ppOcrPacks = intent.getStringArrayListExtra(IndexingServiceCommandDispatcher.EXTRA_PPOCR_PACKS)?.ifEmpty { arrayListOf("en") } ?: arrayListOf("en"),
            rescanAll = intent.getBooleanExtra(IndexingServiceCommandDispatcher.EXTRA_RESCAN_ALL, false),
            modelId = intent.getStringExtra(IndexingServiceCommandDispatcher.EXTRA_MODEL) ?: "fast",
            engineId = intent.getStringExtra(IndexingServiceCommandDispatcher.EXTRA_ENGINE_ID) ?: "tesseract"
        )
        IndexingServiceCommandDispatcher.ACTION_START_FACE -> {
            faceRunner.runFace(
                rescanAll = intent.getBooleanExtra(IndexingServiceCommandDispatcher.EXTRA_RESCAN_ALL, false),
                engineId = intent.getStringExtra(IndexingServiceCommandDispatcher.EXTRA_ENGINE_ID) ?: YoloFaceConstants.ENGINE_ID,
                retryFailedOnly = intent.getBooleanExtra(IndexingServiceCommandDispatcher.EXTRA_RETRY_FAILED_ONLY, false),
                folderFilter = intent.getStringArrayListExtra(IndexingServiceCommandDispatcher.EXTRA_FOLDERS)?.toSet()
            )
            null
        }
        IndexingServiceCommandDispatcher.ACTION_START_LOCATION -> {
            locationRunner.run(rescanAll = intent.getBooleanExtra(IndexingServiceCommandDispatcher.EXTRA_RESCAN_ALL, false))
            null
        }
        IndexingServiceCommandDispatcher.ACTION_DOWNLOAD_MODEL -> {
            faceRunner.downloadModel(
                force = intent.getBooleanExtra(IndexingServiceCommandDispatcher.EXTRA_FORCE, false),
                engineId = intent.getStringExtra(IndexingServiceCommandDispatcher.EXTRA_ENGINE_ID) ?: YoloFaceConstants.ENGINE_ID
            )
            null
        }
        IndexingServiceCommandDispatcher.ACTION_START_AI -> aiVisionRunner.run(
            rescanAll = intent.getBooleanExtra(IndexingServiceCommandDispatcher.EXTRA_RESCAN_ALL, false),
            retryFailedOnly = intent.getBooleanExtra(IndexingServiceCommandDispatcher.EXTRA_RETRY_FAILED_ONLY, false)
        )
        IndexingServiceCommandDispatcher.ACTION_START_SEMANTIC -> semanticRunner.run(
            rescanAll = intent.getBooleanExtra(IndexingServiceCommandDispatcher.EXTRA_RESCAN_ALL, false)
        )
        IndexingServiceCommandDispatcher.ACTION_DOWNLOAD_SEMANTIC_MODEL -> {
            semanticRunner.downloadModel(force = intent.getBooleanExtra(IndexingServiceCommandDispatcher.EXTRA_FORCE, false))
            null
        }
        IndexingServiceCommandDispatcher.ACTION_START_KNOWLEDGE -> knowledgeRunner.run(
            rescanAll = intent.getBooleanExtra(IndexingServiceCommandDispatcher.EXTRA_RESCAN_ALL, false)
        )
        IndexingServiceCommandDispatcher.ACTION_START_SPEECH -> speechRunner.run(
            rescanAll = intent.getBooleanExtra(IndexingServiceCommandDispatcher.EXTRA_RESCAN_ALL, false),
            retryFailedOnly = intent.getBooleanExtra(IndexingServiceCommandDispatcher.EXTRA_RETRY_FAILED_ONLY, false)
        )
        IndexingServiceCommandDispatcher.ACTION_START_VISUAL_GRAPH -> visualGraphRunner.run(
            mode = intent.getStringExtra(IndexingServiceCommandDispatcher.EXTRA_VISUAL_GRAPH_MODE) ?: IndexingForegroundService.getVisualGraphMode(runnerContext.appContext)
        )
        IndexingServiceCommandDispatcher.ACTION_START_BOOKMARKS -> bookmarkRunner.run(
            rescanAll = intent.getBooleanExtra(IndexingServiceCommandDispatcher.EXTRA_RESCAN_ALL, false)
        )
        IndexingServiceCommandDispatcher.ACTION_START_OCR_ENRICH -> ocrEnrichRunner.run(
            rescanAll = intent.getBooleanExtra(IndexingServiceCommandDispatcher.EXTRA_RESCAN_ALL, false)
        )
        else -> null
    }

    fun taskKeyForAction(action: String): String? = when (action) {
        IndexingServiceCommandDispatcher.ACTION_START_OCR -> IndexingForegroundService.TASK_OCR
        IndexingServiceCommandDispatcher.ACTION_START_FACE -> IndexingForegroundService.TASK_FACE
        IndexingServiceCommandDispatcher.ACTION_START_LOCATION -> IndexingForegroundService.TASK_LOCATION
        IndexingServiceCommandDispatcher.ACTION_DOWNLOAD_MODEL -> IndexingForegroundService.TASK_MODEL
        IndexingServiceCommandDispatcher.ACTION_START_AI -> IndexingForegroundService.TASK_AI
        IndexingServiceCommandDispatcher.ACTION_START_SEMANTIC -> IndexingForegroundService.TASK_SEMANTIC
        IndexingServiceCommandDispatcher.ACTION_DOWNLOAD_SEMANTIC_MODEL -> IndexingForegroundService.TASK_SEMANTIC_MODEL
        IndexingServiceCommandDispatcher.ACTION_START_KNOWLEDGE -> IndexingForegroundService.TASK_KNOWLEDGE
        IndexingServiceCommandDispatcher.ACTION_START_SPEECH -> IndexingForegroundService.TASK_SPEECH
        IndexingServiceCommandDispatcher.ACTION_START_VISUAL_GRAPH -> IndexingForegroundService.TASK_VISUAL_GRAPH
        IndexingServiceCommandDispatcher.ACTION_START_BOOKMARKS -> IndexingForegroundService.TASK_BOOKMARKS
        IndexingServiceCommandDispatcher.ACTION_START_OCR_ENRICH -> IndexingForegroundService.TASK_OCR_ENRICH
        else -> null
    }
}

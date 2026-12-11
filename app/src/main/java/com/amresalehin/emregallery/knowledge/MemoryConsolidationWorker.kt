package com.amresalehin.emregallery.knowledge

import android.content.Context
import android.os.Process
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import com.amresalehin.emregallery.IndexingForegroundService
import com.amresalehin.emregallery.data.FuzzySearchMatcher
import com.amresalehin.emregallery.data.MediaRepository
import com.amresalehin.emregallery.data.PreferencesRepository
import com.amresalehin.emregallery.semantic.MediaKnowledgeEmbedder
import com.amresalehin.emregallery.semantic.SemanticIndexingSettings
import com.amresalehin.emregallery.semantic.SemanticModelManager
import com.amresalehin.emregallery.semantic.SemanticVectorMath
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext
import java.util.concurrent.TimeUnit

data class ConsolidationRunStats(
    val prunedStaleMedia: Int,
    val mergedEntities: Int,
    val prunedWeakNodes: Int
)

/**
 * Background "Dreaming" Worker that periodically consolidates Emre Gallery's knowledge graph
 * while the device is charging and idle:
 * 1. Prunes removed, hidden, binned, or user-muted media.
 * 2. Performs cross-modal entity resolution (Face PERSON <-> OCR/VLM PERSON/CONCEPT/PLACE)
 *    using alias variants, fuzzy lexical similarity, and optional dense text embeddings.
 * 3. Decays and prunes unreinforced one-off noise nodes while strictly preserving
 *    USER_VERIFIED, pinned, and personal NOTE nodes.
 */
class MemoryConsolidationWorker(
    appContext: Context,
    params: WorkerParameters
) : CoroutineWorker(appContext, params) {

    override suspend fun doWork(): Result = withContext(Dispatchers.IO) {
        runCatching { Process.setThreadPriority(Process.THREAD_PRIORITY_BACKGROUND) }

        if (IndexingForegroundService.isTaskActiveInProcess(IndexingForegroundService.TASK_KNOWLEDGE)) {
            return@withContext Result.retry()
        }

        val store = KnowledgeGraphStore.getInstance(applicationContext)
        val prefs = PreferencesRepository.getInstance(applicationContext)
        val hiddenUris = runCatching { prefs.hidden.first() }.getOrDefault(emptySet())
        val binUris = runCatching { prefs.bin.first() }.getOrDefault(emptySet())
        val mutedUris = store.getMutedMediaUris()

        val liveUris = runCatching {
            MediaRepository(applicationContext.contentResolver).loadMediaOrThrow()
                .asSequence()
                .filterNot {
                    it.isTrashed || it.uri in hiddenUris || it.uri in binUris || it.uri in mutedUris
                }
                .mapTo(HashSet()) { it.uri }
        }.getOrElse {
            return@withContext Result.retry()
        }

        if (liveUris.isEmpty()) {
            // Empty library view (permission change / transient failure): never prune against it.
            return@withContext Result.retry()
        }

        val stats = runConsolidationPass(
            context = applicationContext,
            store = store,
            liveMediaUris = liveUris
        )

        if (stats.prunedStaleMedia > 0 || stats.mergedEntities > 0 || stats.prunedWeakNodes > 0) {
            store.recordEvolutionEvent(
                eventType = KnowledgeEvolutionType.EPISODE_CONSOLIDATED,
                summary = "Background consolidation: merged ${stats.mergedEntities} entities, " +
                    "pruned ${stats.prunedStaleMedia} stale media & ${stats.prunedWeakNodes} noise nodes"
            )
            KnowledgeGraphEvents.notifyUpdated()
        }

        Result.success()
    }

    companion object {
        /**
         * Executes a full consolidation pass (stale media pruning, cross-modal entity resolution,
         * and synaptic decay pruning). Exposed so both WorkManager and tests can invoke it directly.
         */
        fun runConsolidationPass(
            context: Context?,
            store: KnowledgeGraphStore,
            liveMediaUris: Set<String>? = null,
            nowMillis: Long = System.currentTimeMillis()
        ): ConsolidationRunStats {
            var prunedMedia = 0
            if (!liveMediaUris.isNullOrEmpty()) {
                val mutedUris = store.getMutedMediaUris()
                val effectiveLive = if (mutedUris.isEmpty()) liveMediaUris else (liveMediaUris - mutedUris)
                val beforeMedia = store.getIngestedHashes().size
                store.pruneRemovedMedia(effectiveLive)
                prunedMedia = (beforeMedia - store.getIngestedHashes().size).coerceAtLeast(0)
            }

            val mergedCount = resolveCrossModalEntities(context = context, store = store)
            val prunedWeak = store.pruneDecayedNoiseNodes(
                minActivation = 0.38f,
                minAgeDays = 30L,
                nowMillis = nowMillis
            )
            return ConsolidationRunStats(
                prunedStaleMedia = prunedMedia,
                mergedEntities = mergedCount,
                prunedWeakNodes = prunedWeak
            )
        }

        /**
         * Resolves duplicate entities across modalities (e.g., Face cluster "Dr. Sen" vs OCR "Dr Sen",
         * VLM "Neurology" vs OCR "Neurology Ward" alias, GPS "Kolkata" vs VLM "Kolkata, India").
         * Always keeps USER_VERIFIED or higher-evidence nodes as canonical merge targets and never
         * auto-merges two distinct USER_VERIFIED nodes.
         */
        internal fun resolveCrossModalEntities(
            context: Context?,
            store: KnowledgeGraphStore
        ): Int {
            val resolvableTypes = listOf(
                KnowledgeNodeType.PERSON,
                KnowledgeNodeType.PLACE,
                KnowledgeNodeType.CONCEPT
            )
            val profile = context?.let {
                runCatching { SemanticIndexingSettings.getSelectedProfile(it) }.getOrNull()
            }
            val embedderReady = context != null && profile != null &&
                runCatching { SemanticModelManager.isKnowledgeModelInstalled(context, profile) }.getOrDefault(false)

            val allNodes = resolvableTypes
                .flatMap { type -> store.getNodesByType(type, limit = 500) }
                .filterNot { it.isMuted }
            if (allNodes.size < 2) return 0

            val vectors: Map<String, FloatArray> = if (embedderReady && context != null && profile != null) {
                buildMap {
                    for (node in allNodes) {
                        if (node.type == KnowledgeNodeType.CONCEPT) {
                            runCatching { MediaKnowledgeEmbedder.embedText(context, node.label, profile) }
                                .getOrNull()
                                ?.let { put(node.id, it) }
                        }
                    }
                }
            } else {
                emptyMap()
            }

            fun typeSpecificity(type: KnowledgeNodeType): Int = when (type) {
                KnowledgeNodeType.PERSON -> 3
                KnowledgeNodeType.PLACE -> 2
                KnowledgeNodeType.CONCEPT -> 1
                else -> 0
            }

            val absorbed = HashSet<String>()
            val ranked = allNodes.sortedWith(
                compareByDescending<KnowledgeNode> { it.source == KnowledgeSource.USER_VERIFIED }
                    .thenByDescending { it.isPinned }
                    .thenByDescending { typeSpecificity(it.type) }
                    .thenByDescending { it.evidenceCount }
                    .thenByDescending { it.strength }
            )

            var merged = 0
            for (i in ranked.indices) {
                val target = ranked[i]
                if (target.id in absorbed) continue
                val targetVariants = MultimodalKnowledgeExtractor.canonicalAliasVariants(target.label, target.type).toSet()
                val targetVec = vectors[target.id]

                for (j in i + 1 until ranked.size) {
                    val candidate = ranked[j]
                    if (candidate.id in absorbed) continue
                    if (target.source == KnowledgeSource.USER_VERIFIED &&
                        candidate.source == KnowledgeSource.USER_VERIFIED
                    ) continue

                    val sameType = target.type == candidate.type
                    val crossTypeAllowed = !sameType && (
                        (target.type == KnowledgeNodeType.PERSON && candidate.type == KnowledgeNodeType.CONCEPT) ||
                            (target.type == KnowledgeNodeType.PLACE && candidate.type == KnowledgeNodeType.CONCEPT)
                        )
                    if (!sameType && !crossTypeAllowed) continue

                    val candVariants = MultimodalKnowledgeExtractor.canonicalAliasVariants(
                        candidate.label,
                        if (crossTypeAllowed) target.type else candidate.type
                    )
                    val variantMatch = candVariants.any { it in targetVariants }
                    val fuzzyThreshold = if (sameType) 88 else 92
                    val minFuzzyLen = if (sameType) 4 else 5
                    val fuzzyMatch = !variantMatch &&
                        target.label.length >= minFuzzyLen &&
                        candidate.label.length >= minFuzzyLen &&
                        FuzzySearchMatcher.score(target.label, candidate.label) >= fuzzyThreshold
                    val vectorMatch = if (sameType && target.type == KnowledgeNodeType.CONCEPT &&
                        !variantMatch && !fuzzyMatch && targetVec != null
                    ) {
                        val candVec = vectors[candidate.id]
                        candVec != null && targetVec.size == candVec.size &&
                            SemanticVectorMath.dotProduct(targetVec, candVec) >= 0.86f
                    } else {
                        false
                    }

                    if (variantMatch || fuzzyMatch || vectorMatch) {
                        if (store.mergeNodes(sourceNodeId = candidate.id, targetNodeId = target.id)) {
                            absorbed.add(candidate.id)
                            merged++
                        }
                    }
                }
            }
            return merged
        }
    }
}

object MemoryConsolidationScheduler {
    private const val UNIQUE_PERIODIC_WORK = "memory_consolidation_dream_worker"
    private const val UNIQUE_IMMEDIATE_WORK = "memory_consolidation_dream_now"

    fun schedule(context: Context) {
        val constraints = Constraints.Builder()
            .setRequiresCharging(true)
            .setRequiresDeviceIdle(true)
            .setRequiresBatteryNotLow(true)
            .build()

        val request = PeriodicWorkRequestBuilder<MemoryConsolidationWorker>(24, TimeUnit.HOURS)
            .setConstraints(constraints)
            .build()

        runCatching {
            WorkManager.getInstance(context.applicationContext)
                .enqueueUniquePeriodicWork(UNIQUE_PERIODIC_WORK, ExistingPeriodicWorkPolicy.KEEP, request)
        }
    }

    fun runNow(context: Context) {
        val request = OneTimeWorkRequestBuilder<MemoryConsolidationWorker>().build()
        runCatching {
            WorkManager.getInstance(context.applicationContext)
                .enqueueUniqueWork(
                    UNIQUE_IMMEDIATE_WORK,
                    androidx.work.ExistingWorkPolicy.KEEP,
                    request
                )
        }
    }
}

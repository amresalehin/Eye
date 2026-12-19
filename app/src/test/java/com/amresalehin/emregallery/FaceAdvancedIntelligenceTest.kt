package com.amresalehin.emregallery

import android.content.Context
import android.graphics.RectF
import androidx.test.core.app.ApplicationProvider
import com.amresalehin.emregallery.data.MediaItem
import com.amresalehin.emregallery.data.MemoryStoryBuilder
import com.amresalehin.emregallery.data.StoryLocation
import com.amresalehin.emregallery.face.BuffaloLFaceEngine
import com.amresalehin.emregallery.face.CandidateClusterContext
import com.amresalehin.emregallery.face.CorrectionActionType
import com.amresalehin.emregallery.face.EmbeddingProvenance
import com.amresalehin.emregallery.face.VideoFaceRecognizer
import com.amresalehin.emregallery.face.FaceClusterStore
import com.amresalehin.emregallery.face.MediaRecognitionContext
import com.amresalehin.emregallery.face.PetDetection
import com.amresalehin.emregallery.face.PetSpecies
import com.amresalehin.emregallery.face.RecognitionContextScorer
import com.amresalehin.emregallery.face.VideoFaceTracker
import com.amresalehin.emregallery.face.VideoFrameFaceObservation
import com.amresalehin.emregallery.face.VideoFrameSamplingPolicy
import com.amresalehin.emregallery.face.VideoSampledFrameDetections
import com.amresalehin.emregallery.ui.PeopleSearchEngine
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class FaceAdvancedIntelligenceTest {

    private lateinit var context: Context
    private lateinit var store: FaceClusterStore

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        context.deleteDatabase("face_index.db")
        store = FaceClusterStore(context)
    }

    private fun embedding(seed: Int, dim: Int = 512): FloatArray {
        val arr = FloatArray(dim)
        val start = (seed * 32) % dim
        for (i in start until (start + 32).coerceAtMost(dim)) {
            arr[i] = 1.0f
        }
        return store.normalize(arr)
    }

    private fun blendedEmbedding(seedA: Int, seedB: Int, weightB: Float, dim: Int = 512): FloatArray {
        val a = embedding(seedA, dim)
        val b = embedding(seedB, dim)
        val out = FloatArray(dim) { i -> a[i] * (1f - weightB) + b[i] * weightB }
        return store.normalize(out)
    }

    // -------------------------------------------------------------------------
    // 1. Automatic Pet Recognition (animal detection != manual profile toggle)
    // -------------------------------------------------------------------------

    @Test
    fun autoPetDetectionIsDistinctFromManualProfileToggleAndPartitionsBySpecies() {
        // Human profile manually marked as isPet is NOT autoDetectedPet
        store.addFace("content://media/human_1", 0, embedding(1), bounds = RectF(10f, 10f, 100f, 100f))
        val humanId = store.facesForMedia("content://media/human_1", BuffaloLFaceEngine.ENGINE_ID).first().personId!!
        store.setPersonIsPet(humanId, true)

        val dogEmb = embedding(5, dim = 64)
        val dogId1 = store.addOrClusterPetDetection(
            detection = PetDetection(
                mediaUri = "content://media/dog_1",
                species = PetSpecies.DOG,
                confidence = 0.88f,
                detectionSource = "semantic_clip",
                visualEmbedding = dogEmb
            ),
            engineId = BuffaloLFaceEngine.ENGINE_ID
        )!!
        val dogId2 = store.addOrClusterPetDetection(
            detection = PetDetection(
                mediaUri = "content://media/dog_2",
                species = PetSpecies.DOG,
                confidence = 0.86f,
                detectionSource = "semantic_clip",
                visualEmbedding = dogEmb
            ),
            engineId = BuffaloLFaceEngine.ENGINE_ID
        )!!
        // Same embedding vector but different species (CAT) must NEVER cluster into DOG identity
        val catId = store.addOrClusterPetDetection(
            detection = PetDetection(
                mediaUri = "content://media/cat_1",
                species = PetSpecies.CAT,
                confidence = 0.90f,
                detectionSource = "ai_metadata",
                visualEmbedding = dogEmb
            ),
            engineId = BuffaloLFaceEngine.ENGINE_ID
        )!!

        assertEquals(dogId1, dogId2)
        assertNotEquals(dogId1, catId)

        val summaries = store.personSummaries(includeHidden = true, engineId = BuffaloLFaceEngine.ENGINE_ID)
            .associateBy { it.id }

        val manualHuman = summaries.getValue(humanId)
        assertTrue(manualHuman.isPet)
        assertFalse(manualHuman.isAutoDetectedPet)
        assertEquals("human", manualHuman.entityType)

        val detectedDog = summaries.getValue(dogId1)
        assertTrue(detectedDog.isPet)
        assertTrue(detectedDog.isAutoDetectedPet)
        assertEquals("pet", detectedDog.entityType)
        assertEquals("dog", detectedDog.petSpecies)
        assertEquals(2, detectedDog.faceCount)

        val detectedCat = summaries.getValue(catId)
        assertTrue(detectedCat.isAutoDetectedPet)
        assertEquals("cat", detectedCat.petSpecies)
    }

    // -------------------------------------------------------------------------
    // 2. Video Recognition (frame sampling, tracking, identity association)
    // -------------------------------------------------------------------------

    @Test
    fun videoSamplingAndTrackingProducesStableTracksAndAssociatesIdentity() {
        val timestamps = VideoFrameSamplingPolicy.sampleTimestampsMicros(durationMillis = 20_000L)
        assertTrue(timestamps.size in 4..VideoFrameSamplingPolicy.MAX_SAMPLED_FRAMES)
        assertEquals(timestamps.sorted(), timestamps)

        val embAlice = embedding(1)
        val embBob = embedding(2)

        val frames = listOf(
            VideoSampledFrameDetections(
                timestampMs = 1_000L,
                frameWidth = 1000,
                frameHeight = 1000,
                faces = listOf(
                    VideoFrameFaceObservation(1_000L, RectF(10f, 10f, 110f, 110f), embAlice, 0.95f, 0.9f),
                    VideoFrameFaceObservation(1_000L, RectF(300f, 10f, 400f, 110f), embBob, 0.90f, 0.85f)
                )
            ),
            VideoSampledFrameDetections(
                timestampMs = 3_000L,
                frameWidth = 1000,
                frameHeight = 1000,
                faces = listOf(
                    // Slight movement of Alice and Bob
                    VideoFrameFaceObservation(3_000L, RectF(18f, 14f, 118f, 114f), embAlice, 0.96f, 0.92f),
                    VideoFrameFaceObservation(3_000L, RectF(308f, 12f, 408f, 112f), embBob, 0.91f, 0.88f)
                )
            ),
            VideoSampledFrameDetections(
                timestampMs = 6_000L,
                frameWidth = 1000,
                frameHeight = 1000,
                faces = listOf(
                    // Alice re-appears on the opposite side after cut (re-ID by embedding)
                    VideoFrameFaceObservation(6_000L, RectF(420f, 20f, 520f, 120f), embAlice, 0.94f, 0.89f)
                )
            )
        )

        val tracks = VideoFaceTracker.buildTracks(mediaUri = "content://media/video_1", frames = frames)
        assertEquals(2, tracks.size)
        val aliceTrack = tracks.first { it.frameCount == 3 }
        assertEquals(1_000L, aliceTrack.startTimeMs)
        assertEquals(6_000L, aliceTrack.endTimeMs)

        // Seed Alice in photos, then associate video tracks
        store.addFace("content://media/photo_alice", 0, embAlice, bounds = RectF(10f, 10f, 110f, 110f))
        val photoAliceId = store.facesForMedia("content://media/photo_alice", BuffaloLFaceEngine.ENGINE_ID).first().personId!!

        val provenance = EmbeddingProvenance(
            engineId = BuffaloLFaceEngine.ENGINE_ID,
            modelVersion = BuffaloLFaceEngine.MODEL_VERSION,
            dimension = BuffaloLFaceEngine.EMBEDDING_DIMENSION
        )
        val persisted = VideoFaceRecognizer.trackAndAssociate(
            mediaUri = "content://media/video_1",
            frames = frames,
            store = store,
            provenance = provenance,
            maxDistance = 0.45f,
            mediaContext = MediaRecognitionContext(
                mediaUri = "content://media/video_1",
                captureTimeMillis = 1_700_000_000_000L,
                isVideo = true
            )
        )
        assertEquals(2, persisted.size)
        val storedTracks = store.getVideoFaceTracks("content://media/video_1", BuffaloLFaceEngine.ENGINE_ID)
        assertEquals(2, storedTracks.size)
        assertTrue(storedTracks.any { it.associatedPersonId == photoAliceId && it.frameCount == 3 })
    }

    // -------------------------------------------------------------------------
    // 3. Recognition Contextual Intelligence (supporting evidence ONLY)
    // -------------------------------------------------------------------------

    @Test
    fun contextHelpsBorderlineVisualMatchButNeverOverridesDissimilarFacesOrSamePhotoConflict() {
        val now = 1_700_000_000_000L
        val obsCtx = MediaRecognitionContext(
            mediaUri = "content://media/burst_2",
            captureTimeMillis = now + 15_000L,
            latitude = 22.5280,
            longitude = 88.3650
        )
        val clusterCtx = CandidateClusterContext(
            personId = "p1",
            captureTimesMillis = listOf(now),
            locations = listOf(22.5281 to 88.3651),
            mediaUris = setOf("content://media/burst_1")
        )

        // Case A: Borderline visual distance (0.48 with threshold 0.45 -> within MAX_VISUAL_SLACK)
        val borderline = RecognitionContextScorer.evaluate(
            rawEmbeddingDistance = 0.48f,
            maxDistance = 0.45f,
            observationContext = obsCtx,
            candidateContext = clusterCtx
        )
        assertTrue(borderline.contextBonus > 0f)
        assertTrue(borderline.adjustedDistance <= 0.45f)
        assertTrue(borderline.visuallyEligibleForContext)

        // Case B: Visually dissimilar face (0.72 with threshold 0.45) MUST be rejected despite identical time & GPS
        val dissimilar = RecognitionContextScorer.evaluate(
            rawEmbeddingDistance = 0.72f,
            maxDistance = 0.45f,
            observationContext = obsCtx,
            candidateContext = clusterCtx
        )
        assertEquals(0f, dissimilar.contextBonus, 0.0001f)
        assertFalse(dissimilar.visuallyEligibleForContext)

        // Case C: Same-photo mutual exclusion blocks matching two faces in the same photo to the same person
        val samePhotoCluster = clusterCtx.copy(mediaUris = setOf("content://media/burst_2"))
        val conflict = RecognitionContextScorer.evaluate(
            rawEmbeddingDistance = 0.15f,
            maxDistance = 0.45f,
            observationContext = obsCtx,
            candidateContext = samePhotoCluster
        )
        assertTrue(conflict.sameMediaConflict)
        assertFalse(conflict.visuallyEligibleForContext)
    }

    // -------------------------------------------------------------------------
    // 4. Granular Privacy (recognition, memories, search independently)
    // -------------------------------------------------------------------------

    @Test
    fun granularPrivacyControlsRecognitionMemoriesAndSearchIndependently() {
        val embA = embedding(1)
        store.addFace("content://media/p_1", 0, embA, bounds = RectF(10f, 10f, 100f, 100f))
        val personId = store.facesForMedia("content://media/p_1", BuffaloLFaceEngine.ENGINE_ID).first().personId!!
        store.renamePerson(personId, "Charlie")

        // Disable recognition ONLY; memories & search remain enabled
        store.setPersonPrivacy(personId, allowRecognition = false, allowMemories = true, allowSearch = true)
        val afterRecDisable = store.personSummaries(includeHidden = true, engineId = BuffaloLFaceEngine.ENGINE_ID)
            .first { it.id == personId }
        assertFalse(afterRecDisable.allowRecognition)
        assertTrue(afterRecDisable.allowMemories)
        assertTrue(afterRecDisable.allowSearch)

        // New identical face must NOT auto-attach to Charlie when allowRecognition=false
        store.addFace("content://media/p_2", 0, embA, bounds = RectF(10f, 10f, 100f, 100f))
        val secondPersonId = store.facesForMedia("content://media/p_2", BuffaloLFaceEngine.ENGINE_ID).first().personId!!
        assertNotEquals(personId, secondPersonId)

        // Search still finds Charlie because allowSearch=true
        val searchBefore = PeopleSearchEngine.filterPeopleByName(listOf(afterRecDisable), "Charlie")
        assertEquals(1, searchBefore.size)

        // Disable search ONLY; memories still allowed
        store.setPersonPrivacy(personId, allowRecognition = false, allowMemories = true, allowSearch = false)
        val afterSearchDisable = store.personSummaries(includeHidden = true, engineId = BuffaloLFaceEngine.ENGINE_ID)
            .first { it.id == personId }
        assertTrue(PeopleSearchEngine.filterPeopleByName(listOf(afterSearchDisable), "Charlie").isEmpty())
        assertTrue(store.getMemoryExcludedMediaUris(BuffaloLFaceEngine.ENGINE_ID).isEmpty())

        // Disable memories ONLY
        store.setPersonPrivacy(personId, allowRecognition = true, allowMemories = false, allowSearch = true)
        val excludedUris = store.getMemoryExcludedMediaUris(BuffaloLFaceEngine.ENGINE_ID)
        assertTrue("content://media/p_1" in excludedUris)

        val baseTime = 1_700_000_000_000L
        val items = (1..6).map { i ->
            MediaItem(
                id = i.toLong(),
                uri = if (i == 1) "content://media/p_1" else "content://media/other_$i",
                name = "img_$i.jpg",
                mimeType = "image/jpeg",
                dateAddedSeconds = (baseTime + i * 60_000L) / 1000L,
                dateTakenMillis = baseTime + i * 60_000L,
                sizeBytes = 1024L,
                width = 1000,
                height = 1000,
                relativePath = "DCIM/Camera",
                isVideo = false,
                durationMillis = 0L
            )
        }
        val locations = items.associate { it.uri to StoryLocation(22.5280, 88.3650) }
        val stories = MemoryStoryBuilder.build(
            source = items,
            locations = locations,
            excludedMediaUris = excludedUris
        )
        assertTrue(stories.all { story -> story.items.none { it.uri == "content://media/p_1" } })
    }

    // -------------------------------------------------------------------------
    // 5. Persistent Correction History (recover & undo after app restart)
    // -------------------------------------------------------------------------

    @Test
    fun correctionHistoryPersistsAcrossStoreReinstantiationAndUndoesCleanly() {
        store.addFace("content://media/h_1", 0, embedding(1), bounds = RectF(10f, 10f, 100f, 100f))
        store.addFace("content://media/h_2", 0, embedding(2), bounds = RectF(10f, 10f, 100f, 100f))
        val p1 = store.facesForMedia("content://media/h_1", BuffaloLFaceEngine.ENGINE_ID).first().personId!!
        val p2 = store.facesForMedia("content://media/h_2", BuffaloLFaceEngine.ENGINE_ID).first().personId!!

        store.renamePerson(p1, "Diana")
        store.renamePerson(p2, "Evan")
        store.mergePeopleWithUndoSnapshot(listOf(p1, p2), targetPersonId = p1)

        // Simulate full app restart by closing and opening a brand-new FaceClusterStore instance
        store.close()
        val restartedStore = FaceClusterStore(context)
        try {
            val history = restartedStore.getCorrectionHistory(engineId = BuffaloLFaceEngine.ENGINE_ID)
            assertTrue(history.size >= 3)
            val latestMerge = history.first()
            assertEquals(CorrectionActionType.MERGE_PEOPLE, latestMerge.actionType)

            // Undo merge after restart
            assertTrue(restartedStore.undoCorrectionById(latestMerge.id))
            val peopleAfterMergeUndo = restartedStore.personSummaries(includeHidden = true, engineId = BuffaloLFaceEngine.ENGINE_ID)
                .associateBy { it.id }
            assertNotNull(peopleAfterMergeUndo[p1])
            assertNotNull(peopleAfterMergeUndo[p2])
            assertEquals("Diana", peopleAfterMergeUndo[p1]?.displayName)
            assertEquals("Evan", peopleAfterMergeUndo[p2]?.displayName)

            // Undo rename of p2 ("Evan" -> unnamed) after restart
            val evanRename = restartedStore.getCorrectionHistory(engineId = BuffaloLFaceEngine.ENGINE_ID)
                .first { it.actionType == CorrectionActionType.RENAME_PERSON }
            assertTrue(restartedStore.undoCorrectionById(evanRename.id))
            val p2AfterRenameUndo = restartedStore.personSummaries(includeHidden = true, engineId = BuffaloLFaceEngine.ENGINE_ID)
                .first { it.id == p2 }
            assertFalse(p2AfterRenameUndo.isNamed)
        } finally {
            restartedStore.close()
        }
    }
}

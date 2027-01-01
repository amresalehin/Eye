package com.amresalehin.emre.people.data

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.amresalehin.emre.people.engine.InlineFaceAssigner
import com.amresalehin.emre.people.engine.RawFaceDetection
import com.amresalehin.emre.ai.settings.AiMediaAnalysis
import com.amresalehin.emre.people.engine.PetDetection
import com.amresalehin.emre.people.engine.PetRecognitionEngine
import com.amresalehin.emre.people.engine.PetSpecies
import com.amresalehin.emre.people.engine.YoloFaceConstants
import com.amresalehin.emre.people.engine.YoloFacePipeline
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class FaceClusterStoreFeaturesTest {

    private lateinit var context: Context
    private lateinit var store: FaceClusterStore
    private val engineId = YoloFaceConstants.ENGINE_ID

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        FaceClusterStore.resetInstanceForRestore()
        context.deleteDatabase(FaceClusterStore.DB_NAME)
        store = FaceClusterStore.getInstance(context)
    }

    @After
    fun tearDown() {
        FaceClusterStore.resetInstanceForRestore()
        context.deleteDatabase(FaceClusterStore.DB_NAME)
    }

    private fun unitVec(x: Float, y: Float, z: Float = 0f): FloatArray =
        YoloFacePipeline.l2Normalize(floatArrayOf(x, y, z, 0f))

    @Test
    fun mergeSuggestions_findsSimilarPeopleAndRespectsDismissal() {
        val embA1 = unitVec(1f, 0.0f)
        val embA2 = unitVec(0.999f, 0.04f)
        val embB1 = unitVec(0.96f, 0.28f) // cosine distance ~0.04-0.06 from A
        val embB2 = unitVec(0.955f, 0.295f)
        val embC1 = unitVec(0.0f, 1.0f) // orthogonal person
        val embC2 = unitVec(0.02f, 0.999f)

        store.replaceFacesForMedia("content://p/1", listOf(RawFaceDetection(0.1f, 0.1f, 0.4f, 0.4f, 0.95f, embedding = embA1)), 1000L, engineId)
        store.replaceFacesForMedia("content://p/2", listOf(RawFaceDetection(0.1f, 0.1f, 0.4f, 0.4f, 0.95f, embedding = embA2)), 2000L, engineId)
        store.replaceFacesForMedia("content://p/3", listOf(RawFaceDetection(0.1f, 0.1f, 0.4f, 0.4f, 0.95f, embedding = embB1)), 3000L, engineId)
        store.replaceFacesForMedia("content://p/4", listOf(RawFaceDetection(0.1f, 0.1f, 0.4f, 0.4f, 0.95f, embedding = embB2)), 4000L, engineId)
        store.replaceFacesForMedia("content://p/5", listOf(RawFaceDetection(0.1f, 0.1f, 0.4f, 0.4f, 0.95f, embedding = embC1)), 5000L, engineId)
        store.replaceFacesForMedia("content://p/6", listOf(RawFaceDetection(0.1f, 0.1f, 0.4f, 0.4f, 0.95f, embedding = embC2)), 6000L, engineId)

        // Strict threshold keeps A, B, C as 3 distinct people
        store.reclusterAll(distanceThreshold = 0.02, engineId = engineId)
        val people = store.loadVisiblePeopleCached(engineId)
        assertEquals(3, people.size)

        // Merge suggestion threshold 0.10 should pair A and B, not C
        val suggestions = store.findMergeSuggestions(engineId = engineId, maxDistance = 0.10)
        assertEquals(1, suggestions.size)
        val s = suggestions.first()

        // Dismissing removes it permanently
        store.dismissMergeSuggestion(s.source.id, s.target.id, engineId)
        assertTrue(store.findMergeSuggestions(engineId = engineId, maxDistance = 0.10).isEmpty())
    }

    @Test
    fun undoHistory_revertsRenameAndMerge() {
        val embA = unitVec(1f, 0f)
        val embB = unitVec(0f, 1f)
        store.replaceFacesForMedia("content://u/1", listOf(RawFaceDetection(0.1f, 0.1f, 0.4f, 0.4f, 0.95f, embedding = embA)), 1000L, engineId)
        store.replaceFacesForMedia("content://u/2", listOf(RawFaceDetection(0.1f, 0.1f, 0.4f, 0.4f, 0.95f, embedding = embA)), 2000L, engineId)
        store.replaceFacesForMedia("content://u/3", listOf(RawFaceDetection(0.1f, 0.1f, 0.4f, 0.4f, 0.95f, embedding = embB)), 3000L, engineId)
        store.replaceFacesForMedia("content://u/4", listOf(RawFaceDetection(0.1f, 0.1f, 0.4f, 0.4f, 0.95f, embedding = embB)), 4000L, engineId)
        store.reclusterAll(distanceThreshold = 0.20, engineId = engineId)

        val initial = store.loadVisiblePeopleCached(engineId)
        assertEquals(2, initial.size)
        val p1 = initial[0]
        val p2 = initial[1]

        // Rename + undo
        store.renamePerson(p1.id, "Alice")
        assertEquals("Alice", store.loadVisiblePeopleCached(engineId).first { it.id == p1.id }.displayName)
        assertNotNull(store.undoLastCorrection(engineId))
        assertEquals("", store.loadVisiblePeopleCached(engineId).first { it.id == p1.id }.displayName)

        // Merge + undo
        store.mergePeople(p2.id, p1.id)
        assertEquals(1, store.loadVisiblePeopleCached(engineId).size)
        assertEquals(4, store.loadVisiblePeopleCached(engineId).first().faceCount)
        assertNotNull(store.undoLastCorrection(engineId))
        assertEquals(2, store.loadVisiblePeopleCached(engineId).size)
    }

    @Test
    fun socialFeatures_meAnchorRelationsFactsCoAppearancesAndSoloGroupFilters() {
        val embMe = unitVec(1f, 0f, 0f)
        val embSis = unitVec(0f, 1f, 0f)
        val embFriend = unitVec(0f, 0f, 1f)

        // Photo 1: Me solo
        store.replaceFacesForMedia(
            "content://g/solo_me",
            listOf(RawFaceDetection(0.1f, 0.1f, 0.4f, 0.4f, 0.95f, embedding = embMe)),
            1000L,
            engineId
        )
        // Photo 2: Group photo (Me + Sister)
        store.replaceFacesForMedia(
            "content://g/group_1",
            listOf(
                RawFaceDetection(0.1f, 0.1f, 0.4f, 0.4f, 0.95f, embedding = embMe),
                RawFaceDetection(0.5f, 0.1f, 0.8f, 0.4f, 0.95f, embedding = embSis)
            ),
            2000L,
            engineId
        )
        // Photo 3: Group photo (Me + Sister + Friend)
        store.replaceFacesForMedia(
            "content://g/group_2",
            listOf(
                RawFaceDetection(0.1f, 0.1f, 0.3f, 0.3f, 0.95f, embedding = embMe),
                RawFaceDetection(0.4f, 0.1f, 0.6f, 0.3f, 0.95f, embedding = embSis),
                RawFaceDetection(0.7f, 0.1f, 0.9f, 0.3f, 0.95f, embedding = embFriend)
            ),
            3000L,
            engineId
        )
        // Photo 4: Friend solo (so Friend has >= 2 faces)
        store.replaceFacesForMedia(
            "content://g/solo_friend",
            listOf(RawFaceDetection(0.1f, 0.1f, 0.4f, 0.4f, 0.95f, embedding = embFriend)),
            4000L,
            engineId
        )

        store.reclusterAll(distanceThreshold = 0.20, engineId = engineId)
        val people = store.loadVisiblePeopleCached(engineId)
        assertEquals(3, people.size)

        val meId = store.facesForMedia("content://g/solo_me", engineId).first().personId!!
        val sisId = store.facesForMedia("content://g/group_1", engineId).first { it.personId != meId }.personId!!
        val friendId = store.facesForMedia("content://g/solo_friend", engineId).first().personId!!

        store.renamePerson(meId, "Amre")
        store.renamePerson(sisId, "Jui")
        store.renamePerson(friendId, "Alex")

        // Mark Me
        store.setPersonAsMe(meId, true)
        assertEquals(meId, store.getMePerson(engineId)?.id)
        assertEquals(listOf(meId), store.findPeopleByRelationQuery("me", engineId).map { it.id })

        // Relationship graph + natural language query
        store.upsertPersonRelation(fromPersonId = sisId, toPersonId = meId, relationType = PersonRelationType.SIBLING.key, label = "Sister")
        assertTrue(store.relationsForPerson(sisId).any { it.toPersonId == meId && it.label == "Sister" })
        assertTrue(store.relationsForPerson(meId).any { it.toPersonId == sisId && it.relationType == "sibling" })
        assertEquals(listOf(sisId), store.findPeopleByRelationQuery("my sister", engineId).map { it.id })

        // Fact memory / aliases
        store.addPersonFact(friendId, "Nickname", "Lex")
        assertEquals(1, store.factsForPerson(friendId).size)
        assertEquals(listOf(friendId), store.findPeopleByFactOrAlias("Lex", engineId).map { it.id })

        // Co-appearances
        val coApps = store.coAppearancesForPerson(meId)
        assertEquals(2, coApps.size)
        assertEquals(sisId, coApps[0].person.id)
        assertEquals(2, coApps[0].sharedPhotoCount)
        assertEquals(friendId, coApps[1].person.id)
        assertEquals(1, coApps[1].sharedPhotoCount)

        // Shared media & Solo/Group filters
        assertEquals(setOf("content://g/group_1", "content://g/group_2"), store.sharedMediaUris(meId, sisId))
        assertEquals(setOf("content://g/solo_me"), store.mediaUrisByFaceCount(meId, soloOnly = true))
        assertEquals(setOf("content://g/group_1", "content://g/group_2"), store.mediaUrisByFaceCount(meId, soloOnly = false))
    }

    @Test
    fun videoRecognitionSettingsAndKeyframeSampling_workCleanly() {
        assertTrue(FaceRecognitionSettings.isVideoRecognitionEnabled(context))
        FaceRecognitionSettings.setVideoRecognitionEnabled(context, false)
        assertFalse(FaceRecognitionSettings.isVideoRecognitionEnabled(context))
        FaceRecognitionSettings.setVideoRecognitionEnabled(context, true)
        assertTrue(FaceRecognitionSettings.isVideoRecognitionEnabled(context))

        val shortTimes = FaceIndexingRepository.computeVideoSampleTimesUs(1_000L)
        assertEquals(listOf(0L), shortTimes)

        val longTimes = FaceIndexingRepository.computeVideoSampleTimesUs(60_000L)
        assertEquals(16, longTimes.size)
        assertTrue(longTimes.zipWithNext().all { (a, b) -> b > a })

        val emb = unitVec(1f, 0f)
        val blurry = RawFaceDetection(0.1f, 0.1f, 0.4f, 0.4f, score = 0.85f, embedding = emb, blurValue = 50f)
        val sharp = RawFaceDetection(0.1f, 0.1f, 0.4f, 0.4f, score = 0.92f, embedding = emb, blurValue = 400f)
        val other = RawFaceDetection(0.5f, 0.1f, 0.8f, 0.4f, score = 0.90f, embedding = unitVec(0f, 1f), blurValue = 300f)
        val deduped = FaceIndexingRepository.deduplicateVideoDetections(listOf(blurry, other, sharp), maxDistance = 0.25)
        assertEquals(2, deduped.size)
        assertTrue(deduped.any { it.blurValue == 400f })
        assertTrue(deduped.any { it.blurValue == 300f })
    }

    @Test
    fun socialExactGroupComboAndNaturalLanguageQueries_workCleanly() {
        val embMe = unitVec(1f, 0f, 0f)
        val embSis = unitVec(0f, 1f, 0f)
        val embFriend = unitVec(0f, 0f, 1f)

        // Photo 1: solo Me
        store.replaceFacesForMedia("content://nl/solo_me", listOf(RawFaceDetection(0.1f, 0.1f, 0.4f, 0.4f, 0.95f, embedding = embMe)), 1000L, engineId)
        // Photo 2: EXACTLY Me + Sister
        store.replaceFacesForMedia("content://nl/exact_two", listOf(
            RawFaceDetection(0.1f, 0.1f, 0.3f, 0.3f, 0.95f, embedding = embMe),
            RawFaceDetection(0.5f, 0.1f, 0.8f, 0.3f, 0.95f, embedding = embSis)
        ), 2000L, engineId)
        // Photo 3: Me + Sister + Friend (3 people)
        store.replaceFacesForMedia("content://nl/group_three", listOf(
            RawFaceDetection(0.1f, 0.1f, 0.3f, 0.3f, 0.95f, embedding = embMe),
            RawFaceDetection(0.4f, 0.1f, 0.6f, 0.3f, 0.95f, embedding = embSis),
            RawFaceDetection(0.7f, 0.1f, 0.9f, 0.3f, 0.95f, embedding = embFriend)
        ), 3000L, engineId)

        store.reclusterAll(distanceThreshold = 0.20, engineId = engineId)
        val meId = store.facesForMedia("content://nl/solo_me", engineId).first().personId!!
        val sisId = store.facesForMedia("content://nl/exact_two", engineId).first { it.personId != meId }.personId!!
        val friendId = store.facesForMedia("content://nl/group_three", engineId).first { it.personId != meId && it.personId != sisId }.personId!!

        store.renamePerson(meId, "Amre")
        store.renamePerson(sisId, "Jui")
        store.renamePerson(friendId, "Alex")
        store.setPersonAsMe(meId, true)
        store.upsertPersonRelation(sisId, meId, PersonRelationType.SIBLING.key, "Sister")
        store.addPersonFact(friendId, "Nickname", "Lex")

        // Inclusive shared vs exact N-people combo ("恰好这N人")
        assertEquals(setOf("content://nl/exact_two", "content://nl/group_three"), store.sharedMediaUris(meId, sisId))
        assertEquals(setOf("content://nl/exact_two"), store.exactSharedMediaUris(listOf(meId, sisId), engineId))

        // Natural-language queries
        assertEquals(setOf("content://nl/exact_two", "content://nl/group_three"), store.resolveNaturalLanguagePeopleQuery("me and my sister", engineId))
        assertEquals(setOf("content://nl/exact_two"), store.resolveNaturalLanguagePeopleQuery("only me and Jui", engineId))
        assertEquals(setOf("content://nl/solo_me"), store.resolveNaturalLanguagePeopleQuery("Amre solo", engineId))
        assertEquals(setOf("content://nl/group_three"), store.resolveNaturalLanguagePeopleQuery("Lex", engineId))
    }

    @Test
    fun petRecognitionAutomaticAndManualClustering_isSpeciesPartitionedAndIsolatedFromHumans() {
        // 1. AI vision pet detection + idiom rejection
        val hotDogAnalysis = AiMediaAnalysis(
            mediaUri = "content://pet/hotdog",
            title = "Street food hot dog",
            description = "A tasty hot dog at the fair",
            tags = listOf("hot dog", "food"),
            suggestedCollection = ""
        )
        assertNull(PetRecognitionEngine.detectFromAiAnalysis(hotDogAnalysis))

        val goldenAnalysis = AiMediaAnalysis(
            mediaUri = "content://pet/dog_ai",
            title = "Park walk",
            description = "My golden retriever playing fetch",
            tags = listOf("golden retriever", "park"),
            suggestedCollection = ""
        )
        val aiPet = PetRecognitionEngine.detectFromAiAnalysis(goldenAnalysis)
        assertNotNull(aiPet)
        assertEquals(PetSpecies.DOG, aiPet!!.species)
        assertEquals("golden retriever", aiPet.breedHint)

        // 2. Semantic zero-shot pet detection
        val dogProto = unitVec(1f, 0f, 0f)
        val catProto = unitVec(0f, 1f, 0f)
        val humanNeg = unitVec(0f, 0f, 1f)
        val semDet = PetRecognitionEngine.detectFromSemanticEmbedding(
            mediaUri = "content://pet/dog_sem",
            imageEmbedding = unitVec(0.98f, 0.05f, 0.0f),
            speciesPrototypes = mapOf(PetSpecies.DOG to dogProto, PetSpecies.CAT to catProto),
            negativePrototypes = listOf(humanNeg)
        )
        assertNotNull(semDet)
        assertEquals(PetSpecies.DOG, semDet!!.species)

        // 3. Species-partitioned clustering in FaceClusterStore
        val dogEmb1 = unitVec(1f, 0f, 0f)
        val dogEmb2 = unitVec(0.99f, 0.05f, 0f)
        val dogId1 = store.addOrClusterPetDetection(
            PetDetection(mediaUri = "content://pet/d1", species = PetSpecies.DOG, confidence = 0.9f, detectionSource = PetRecognitionEngine.SOURCE_AI_VISION, visualEmbedding = dogEmb1),
            engineId = engineId
        )!!
        val dogId2 = store.addOrClusterPetDetection(
            PetDetection(mediaUri = "content://pet/d2", species = PetSpecies.DOG, confidence = 0.92f, detectionSource = PetRecognitionEngine.SOURCE_AI_VISION, visualEmbedding = dogEmb2),
            engineId = engineId
        )!!
        // Same embedding vector but CAT species must NEVER merge into DOG cluster
        val catId = store.addOrClusterPetDetection(
            PetDetection(mediaUri = "content://pet/c1", species = PetSpecies.CAT, confidence = 0.88f, detectionSource = PetRecognitionEngine.SOURCE_SEMANTIC_VISION, visualEmbedding = dogEmb1),
            engineId = engineId
        )!!
        assertEquals(dogId1, dogId2)
        assertNotEquals(dogId1, catId)

        // 4. Manual pet categorization is distinct from autoDetectedPet
        store.replaceFacesForMedia("content://pet/human1", listOf(RawFaceDetection(0.1f, 0.1f, 0.4f, 0.4f, 0.95f, embedding = unitVec(0f, 0f, 1f))), 1000L, engineId)
        store.reclusterAll(distanceThreshold = 0.20, engineId = engineId)
        val humanId = store.facesForMedia("content://pet/human1", engineId).first().personId!!
        store.setPersonIsPet(humanId, true)

        val allPeople = store.loadAllPeople(engineId).associateBy { it.id }
        assertTrue(allPeople[humanId]!!.isPet)
        assertFalse(allPeople[humanId]!!.autoDetectedPet)
        assertTrue(allPeople[dogId1]!!.isPet)
        assertTrue(allPeople[dogId1]!!.autoDetectedPet)
        assertEquals("dog", allPeople[dogId1]!!.petSpecies)
        assertEquals(setOf("content://pet/d1", "content://pet/d2"), store.mediaUrisForPerson(dogId1))

        // 5. Natural-language pet query
        assertEquals(setOf("content://pet/d1", "content://pet/d2"), store.resolveNaturalLanguagePeopleQuery("my dog", engineId))
        assertEquals(setOf("content://pet/c1"), store.resolveNaturalLanguagePeopleQuery("cat", engineId))

        // 6. Pet recognition setting toggle
        assertTrue(FaceRecognitionSettings.isPetRecognitionEnabled(context))
        FaceRecognitionSettings.setPetRecognitionEnabled(context, false)
        assertFalse(FaceRecognitionSettings.isPetRecognitionEnabled(context))
        FaceRecognitionSettings.setPetRecognitionEnabled(context, true)
    }

    @Test
    fun legacyV6DatabaseMigratesCleanlyWithoutCrashAndPreservesData() {
        FaceClusterStore.resetInstanceForRestore()
        context.deleteDatabase(FaceClusterStore.DB_NAME)
        val dbFile = context.getDatabasePath(FaceClusterStore.DB_NAME)
        dbFile.parentFile?.mkdirs()

        val legacyDb = android.database.sqlite.SQLiteDatabase.openOrCreateDatabase(dbFile, null)
        try {
            legacyDb.execSQL(
                """CREATE TABLE people (
                    id TEXT PRIMARY KEY,
                    name TEXT NOT NULL DEFAULT '',
                    cover_face_id TEXT,
                    cover_media_uri TEXT,
                    cover_face_index INTEGER,
                    is_hidden INTEGER NOT NULL DEFAULT 0,
                    is_pinned INTEGER NOT NULL DEFAULT 0,
                    is_me INTEGER NOT NULL DEFAULT 0,
                    is_pet INTEGER NOT NULL DEFAULT 0,
                    entity_type TEXT NOT NULL DEFAULT 'human',
                    pet_species TEXT NOT NULL DEFAULT '',
                    auto_detected_pet INTEGER NOT NULL DEFAULT 0,
                    pet_confidence REAL NOT NULL DEFAULT 0.0,
                    aliases TEXT NOT NULL DEFAULT '',
                    birthday TEXT NOT NULL DEFAULT '',
                    engine_id TEXT NOT NULL DEFAULT 'buffalo_l',
                    created_at INTEGER NOT NULL,
                    updated_at INTEGER NOT NULL
                )"""
            )
            legacyDb.execSQL(
                """CREATE TABLE clusters (
                    id TEXT PRIMARY KEY,
                    person_id TEXT,
                    display_name TEXT NOT NULL,
                    centroid BLOB NOT NULL,
                    embedding_dim INTEGER NOT NULL DEFAULT 512,
                    engine_id TEXT NOT NULL DEFAULT 'buffalo_l',
                    model_version TEXT NOT NULL DEFAULT 'w600k_r50',
                    face_count INTEGER NOT NULL DEFAULT 0,
                    representative_face_id TEXT,
                    created_at INTEGER NOT NULL DEFAULT 0,
                    updated_at INTEGER NOT NULL
                )"""
            )
            legacyDb.execSQL(
                """CREATE TABLE faces (
                    media_uri TEXT NOT NULL,
                    face_index INTEGER NOT NULL,
                    engine_id TEXT NOT NULL DEFAULT 'buffalo_l',
                    face_id TEXT,
                    cluster_id TEXT,
                    person_id TEXT,
                    embedding BLOB NOT NULL,
                    model_version TEXT NOT NULL DEFAULT 'w600k_r50',
                    embedding_dim INTEGER NOT NULL DEFAULT 512,
                    format_version INTEGER NOT NULL DEFAULT 1,
                    box_left REAL NOT NULL DEFAULT 0.0,
                    box_top REAL NOT NULL DEFAULT 0.0,
                    box_right REAL NOT NULL DEFAULT 0.0,
                    box_bottom REAL NOT NULL DEFAULT 0.0,
                    detection_confidence REAL NOT NULL DEFAULT 1.0,
                    quality_score REAL NOT NULL DEFAULT 1.0,
                    created_at INTEGER NOT NULL DEFAULT 0,
                    PRIMARY KEY(media_uri, face_index, engine_id)
                )"""
            )
            legacyDb.execSQL(
                """CREATE TABLE indexed_media (
                    media_uri TEXT NOT NULL,
                    engine_id TEXT NOT NULL DEFAULT 'buffalo_l',
                    indexed_at INTEGER NOT NULL,
                    face_count INTEGER NOT NULL,
                    status TEXT NOT NULL,
                    error_message TEXT,
                    PRIMARY KEY(media_uri, engine_id)
                )"""
            )
            legacyDb.execSQL(
                """INSERT INTO people (id, name, is_me, aliases, engine_id, created_at, updated_at)
                   VALUES ('p-legacy-1', 'Alice', 1, 'Ali', 'buffalo_l', 1000, 2000)"""
            )
            val emb = FaceClusterStore.encodeFloatArray(FloatArray(512) { if (it == 0) 1f else 0f })
            val clusterCv = android.content.ContentValues().apply {
                put("id", "c-legacy-1")
                put("person_id", "p-legacy-1")
                put("display_name", "Alice")
                put("centroid", emb)
                put("engine_id", "buffalo_l")
                put("face_count", 1)
                put("updated_at", 2000L)
            }
            legacyDb.insert("clusters", null, clusterCv)
            val faceCv = android.content.ContentValues().apply {
                put("media_uri", "content://media/100")
                put("face_index", 0)
                put("engine_id", "buffalo_l")
                put("face_id", "buffalo_l|content://media/100#0")
                put("cluster_id", "c-legacy-1")
                put("person_id", "p-legacy-1")
                put("embedding", emb)
                put("box_left", 0.1)
                put("box_top", 0.1)
                put("box_right", 0.5)
                put("box_bottom", 0.5)
                put("detection_confidence", 0.95)
                put("quality_score", 0.9)
                put("created_at", 2000L)
            }
            legacyDb.insert("faces", null, faceCv)
            legacyDb.execSQL(
                """INSERT INTO indexed_media (media_uri, engine_id, indexed_at, face_count, status)
                   VALUES ('content://media/100', 'buffalo_l', 2000, 1, 'DONE')"""
            )
            legacyDb.version = 6
        } finally {
            legacyDb.close()
        }

        val migratedStore = FaceClusterStore.getInstance(context)
        val visible = migratedStore.loadVisiblePeopleCached("buffalo_l")
        assertEquals(1, visible.size)
        assertEquals("Alice", visible.first().displayName)
        assertTrue(visible.first().isMe)
        val faces = migratedStore.facesForMedia("content://media/100", "buffalo_l")
        assertEquals(1, faces.size)
        val snapshot = migratedStore.getEngineIndexingSnapshot(setOf("content://media/100"), "buffalo_l")
        assertEquals(1, snapshot.indexedCount)
    }

    @Test
    fun higherVersionDatabaseOpensSafelyViaOnDowngrade() {
        FaceClusterStore.resetInstanceForRestore()
        context.deleteDatabase(FaceClusterStore.DB_NAME)
        val s1 = FaceClusterStore.getInstance(context)
        s1.writableDatabase.version = 99
        FaceClusterStore.resetInstanceForRestore()

        val s2 = FaceClusterStore.getInstance(context)
        val visible = s2.loadVisiblePeopleCached("buffalo_l")
        assertEquals(0, visible.size)
    }


    @Test
    fun replaceFacesForMediaBatch_commitsAllMediaInSingleTransactionAndReplacesDuplicates() {
        val embA = unitVec(1f, 0f)
        val embB = unitVec(0f, 1f)
        store.replaceFacesForMediaBatch(
            entries = listOf(
                FaceClusterStore.MediaFacesBatchEntry(
                    mediaUri = "content://batch/1",
                    detections = listOf(RawFaceDetection(0.1f, 0.1f, 0.4f, 0.4f, 0.95f, embedding = embA)),
                    creationTimeMs = 1000L
                ),
                FaceClusterStore.MediaFacesBatchEntry(
                    mediaUri = "content://batch/2",
                    detections = listOf(
                        RawFaceDetection(0.1f, 0.1f, 0.4f, 0.4f, 0.92f, embedding = embA),
                        RawFaceDetection(0.5f, 0.1f, 0.8f, 0.4f, 0.91f, embedding = embB)
                    ),
                    creationTimeMs = 2000L
                ),
                FaceClusterStore.MediaFacesBatchEntry(
                    mediaUri = "content://batch/3",
                    detections = emptyList(),
                    creationTimeMs = 3000L
                )
            ),
            engineId = engineId
        )

        assertEquals(3, store.indexedFaceCount(engineId))
        val indexed = store.getIndexedMediaUris(engineId)
        assertTrue("content://batch/1" in indexed)
        assertTrue("content://batch/2" in indexed)
        assertTrue("content://batch/3" in indexed)

        // Re-scanning batch/2 with 1 face replaces its previous 2 faces cleanly
        store.replaceFacesForMediaBatch(
            entries = listOf(
                FaceClusterStore.MediaFacesBatchEntry(
                    mediaUri = "content://batch/2",
                    detections = listOf(RawFaceDetection(0.1f, 0.1f, 0.4f, 0.4f, 0.96f, embedding = embB)),
                    creationTimeMs = 2000L
                )
            ),
            engineId = engineId
        )
        assertEquals(2, store.indexedFaceCount(engineId))
    }

    @Test
    fun mergeSuggestions_survivesMissingClusterSummaryAndTightQueryCacheIsolation() {
        val embA1 = unitVec(1f, 0.0f)
        val embA2 = unitVec(0.998f, 0.05f)
        val embB1 = unitVec(0.96f, 0.28f) // cosine distance ~0.04 from A
        val embB2 = unitVec(0.955f, 0.295f)

        store.replaceFacesForMedia("content://ms/1", listOf(RawFaceDetection(0.1f, 0.1f, 0.4f, 0.4f, 0.95f, embedding = embA1)), 1000L, engineId)
        store.replaceFacesForMedia("content://ms/2", listOf(RawFaceDetection(0.1f, 0.1f, 0.4f, 0.4f, 0.95f, embedding = embA2)), 2000L, engineId)
        store.replaceFacesForMedia("content://ms/3", listOf(RawFaceDetection(0.1f, 0.1f, 0.4f, 0.4f, 0.95f, embedding = embB1)), 3000L, engineId)
        store.replaceFacesForMedia("content://ms/4", listOf(RawFaceDetection(0.1f, 0.1f, 0.4f, 0.4f, 0.95f, embedding = embB2)), 4000L, engineId)

        // Manually split/create people (which creates cluster_person rows without cluster_summary rows)
        val personA = store.createPersonWithName("Alice", engineId)
        store.assignFacesToPerson(listOf("content://ms/1" to 0, "content://ms/2" to 0), personA, engineId)
        val personB = store.splitFacesIntoNewPerson(listOf("content://ms/3" to 0, "content://ms/4" to 0), "", engineId)
        assertNotEquals(personA, personB)

        // A strict custom maxDistance query must NOT poison the default cache with emptyList()
        val strictEmpty = store.findMergeSuggestions(engineId = engineId, maxDistance = 0.001)
        assertTrue(strictEmpty.isEmpty())

        // Default query must still find the pair by falling back to face embeddings when cluster_summary is missing
        val suggestions = store.findMergeSuggestions(engineId = engineId)
        assertEquals(1, suggestions.size)
        assertEquals(personA, suggestions.first().target.id)
        assertEquals(personB, suggestions.first().source.id)

        // Cache hit should match
        val cached = store.getCachedMergeSuggestions(engineId)
        assertNotNull(cached)
        assertEquals(1, cached!!.size)
    }

    @Test
    fun personReviewSuggestions_findsSingletonsExcludesSamePhotoAndSupportsConfirmAndDismiss() {
        val embA1 = unitVec(1f, 0.0f)
        val embA2 = unitVec(0.999f, 0.04f)
        val embCandidate1 = unitVec(0.95f, 0.31f) // ~0.05 distance (close singleton)
        val embCandidate2 = unitVec(0.92f, 0.39f) // ~0.08 distance (close singleton)
        val embSamePhoto = unitVec(0.98f, 0.19f)  // very close, but in same still photo as person A
        val embDistant = unitVec(0.0f, 1.0f)      // orthogonal (should not be suggested)

        // Person A has 2 photos; photo 2 also contains another face (same-photo conflict)
        store.replaceFacesForMedia("content://rev/a1", listOf(RawFaceDetection(0.1f, 0.1f, 0.4f, 0.4f, 0.95f, embedding = embA1)), 1000L, engineId)
        store.replaceFacesForMedia(
            "content://rev/a2",
            listOf(
                RawFaceDetection(0.1f, 0.1f, 0.4f, 0.4f, 0.95f, embedding = embA2),
                RawFaceDetection(0.5f, 0.1f, 0.8f, 0.4f, 0.95f, embedding = embSamePhoto)
            ),
            2000L,
            engineId
        )
        // Two singletons (1 face each) + one distant face
        store.replaceFacesForMedia("content://rev/cand1", listOf(RawFaceDetection(0.1f, 0.1f, 0.4f, 0.4f, 0.95f, embedding = embCandidate1)), 3000L, engineId)
        store.replaceFacesForMedia("content://rev/cand2", listOf(RawFaceDetection(0.1f, 0.1f, 0.4f, 0.4f, 0.95f, embedding = embCandidate2)), 4000L, engineId)
        store.replaceFacesForMedia("content://rev/other", listOf(RawFaceDetection(0.1f, 0.1f, 0.4f, 0.4f, 0.95f, embedding = embDistant)), 5000L, engineId)

        // Strict threshold keeps candidates as separate singletons
        store.reclusterAll(distanceThreshold = 0.02, engineId = engineId)
        val personAId = store.facesForMedia("content://rev/a1", engineId).first().personId!!

        val suggestions = store.findReviewSuggestionsForPerson(personId = personAId, engineId = engineId, maxDistance = 0.15)
        assertEquals(2, suggestions.size)
        // Ordered closest first; same-photo face and distant face must be excluded
        assertEquals("content://rev/cand1", suggestions[0].face.mediaUri)
        assertEquals("content://rev/cand2", suggestions[1].face.mediaUri)
        assertTrue(suggestions.none { it.face.mediaUri == "content://rev/a2" })
        assertTrue(suggestions.none { it.face.mediaUri == "content://rev/other" })

        // Confirm first suggestion -> face is assigned to personA and disappears from review queue
        store.confirmReviewSuggestion(personAId, "content://rev/cand1", 0, engineId)
        assertTrue("content://rev/cand1" in store.mediaUrisForPerson(personAId))
        val afterConfirm = store.findReviewSuggestionsForPerson(personId = personAId, engineId = engineId, maxDistance = 0.15)
        assertEquals(listOf("content://rev/cand2"), afterConfirm.map { it.face.mediaUri })

        // Dismiss second suggestion -> permanently removed from review queue
        store.dismissReviewSuggestion(personAId, "content://rev/cand2", 0, engineId)
        val afterDismiss = store.findReviewSuggestionsForPerson(personId = personAId, engineId = engineId, maxDistance = 0.15)
        assertTrue(afterDismiss.isEmpty())
    }

    @Test
    fun precomputeAllSuggestions_persistsMergeAndReviewSuggestionsAndPrunesInPlaceOnMerge() {
        val engineId = YoloFaceConstants.ENGINE_ID
        FaceRecognitionSettings.setMinGroupFaces(context, engineId, 2)

        val embA = unitVec(1.0f, 0.0f)
        val embB = unitVec(0.97f, 0.24f)
        val embCand = unitVec(0.88f, 0.47f)
        val embC = unitVec(0.0f, 1.0f)

        store.replaceFacesForMedia("content://pre/a1", listOf(RawFaceDetection(0.1f, 0.1f, 0.4f, 0.4f, 0.99f, emptyList(), embA, 120f, false)), engineId = engineId)
        store.replaceFacesForMedia("content://pre/a2", listOf(RawFaceDetection(0.1f, 0.1f, 0.4f, 0.4f, 0.99f, emptyList(), embA, 120f, false)), engineId = engineId)
        store.replaceFacesForMedia("content://pre/b1", listOf(RawFaceDetection(0.1f, 0.1f, 0.4f, 0.4f, 0.99f, emptyList(), embB, 120f, false)), engineId = engineId)
        store.replaceFacesForMedia("content://pre/b2", listOf(RawFaceDetection(0.1f, 0.1f, 0.4f, 0.4f, 0.99f, emptyList(), embB, 120f, false)), engineId = engineId)
        store.replaceFacesForMedia("content://pre/cand1", listOf(RawFaceDetection(0.1f, 0.1f, 0.4f, 0.4f, 0.98f, emptyList(), embCand, 120f, false)), engineId = engineId)
        store.replaceFacesForMedia("content://pre/c1", listOf(RawFaceDetection(0.1f, 0.1f, 0.4f, 0.4f, 0.99f, emptyList(), embC, 120f, false)), engineId = engineId)
        store.replaceFacesForMedia("content://pre/c2", listOf(RawFaceDetection(0.1f, 0.1f, 0.4f, 0.4f, 0.99f, emptyList(), embC, 120f, false)), engineId = engineId)

        // Cluster tightly so A, B, C, and cand1 remain distinct clusters
        store.runIncrementalClustering(distanceThreshold = 0.01, engineId = engineId)

        // Precompute & persist both merge suggestions and per-person review suggestions
        store.precomputeAllSuggestions(engineId)
        assertTrue(store.hasPersistedMergeSuggestions(engineId))

        val mergeBefore = store.getCachedMergeSuggestions(engineId)
        assertNotNull(mergeBefore)
        assertTrue(mergeBefore!!.isNotEmpty())

        val pair = mergeBefore.first()
        val targetId = pair.target.id
        val sourceId = pair.source.id
        val expectedMergedFaces = pair.target.faceCount + pair.source.faceCount

        // Review suggestions for target should already be cached & persisted
        val reviewBefore = store.getCachedReviewSuggestionsForPerson(targetId, engineId)
        assertNotNull(reviewBefore)
        assertTrue(reviewBefore!!.any { it.face.mediaUri == "content://pre/cand1" })

        // Simulate cold restart (empty RAM caches): persisted SQLite suggestions should still load
        FaceClusterStore.resetInstanceForRestore()
        store = FaceClusterStore.getInstance(context)
        assertTrue(store.hasPersistedMergeSuggestions(engineId))
        val persistedMerge = store.findMergeSuggestions(engineId)
        assertTrue(persistedMerge.any { it.source.id == sourceId && it.target.id == targetId })
        val persistedReview = store.findReviewSuggestionsForPerson(targetId, engineId)
        assertTrue(persistedReview.any { it.face.mediaUri == "content://pre/cand1" })

        // Merge source into target: must update caches in-place immediately (no reload storm)
        store.mergePeople(sourceId, targetId)
        assertTrue(store.isVisiblePeopleCacheFresh(engineId))
        val visAfter = store.getCachedVisiblePeople(engineId)
        assertNotNull(visAfter)
        assertFalse(visAfter!!.any { it.id == sourceId })
        assertEquals(expectedMergedFaces, visAfter.first { it.id == targetId }.faceCount)

        val mergeAfter = store.getCachedMergeSuggestions(engineId)
        assertNotNull(mergeAfter)
        assertFalse(mergeAfter!!.any { it.source.id == sourceId || it.target.id == sourceId })

        // Confirming a review suggestion should also prune in-place without invalidating caches
        val reviewAfterMerge = store.findReviewSuggestionsForPerson(targetId, engineId)
        assertTrue(reviewAfterMerge.any { it.face.mediaUri == "content://pre/cand1" })
        store.confirmReviewSuggestion(targetId, "content://pre/cand1", 0, engineId)
        assertTrue(store.isVisiblePeopleCacheFresh(engineId))
        val reviewAfterConfirm = store.getCachedReviewSuggestionsForPerson(targetId, engineId)
        assertNotNull(reviewAfterConfirm)
        assertFalse(reviewAfterConfirm!!.any { it.face.mediaUri == "content://pre/cand1" })
    }

    @Test
    fun renameAndSplitPeople_updateCachesInPlaceWithoutInvalidationStorm() {
        val engineId = com.amresalehin.emre.people.engine.YoloFaceConstants.ENGINE_ID
        val embA = FloatArray(128) { i -> if (i == 0) 1f else 0f }
        val embB = FloatArray(128) { i -> if (i == 0) 0.92f else if (i == 1) 0.39f else 0f }

        store.replaceFacesForMedia("content://inst/a1", listOf(RawFaceDetection(0.1f, 0.1f, 0.4f, 0.4f, 0.99f, emptyList(), embA, 120f, false)), engineId = engineId)
        store.replaceFacesForMedia("content://inst/a2", listOf(RawFaceDetection(0.1f, 0.1f, 0.4f, 0.4f, 0.99f, emptyList(), embA, 120f, false)), engineId = engineId)
        store.replaceFacesForMedia("content://inst/a3", listOf(RawFaceDetection(0.1f, 0.1f, 0.4f, 0.4f, 0.99f, emptyList(), embA, 120f, false)), engineId = engineId)
        store.replaceFacesForMedia("content://inst/b1", listOf(RawFaceDetection(0.1f, 0.1f, 0.4f, 0.4f, 0.99f, emptyList(), embB, 120f, false)), engineId = engineId)
        store.replaceFacesForMedia("content://inst/b2", listOf(RawFaceDetection(0.1f, 0.1f, 0.4f, 0.4f, 0.99f, emptyList(), embB, 120f, false)), engineId = engineId)

        store.runIncrementalClustering(distanceThreshold = 0.05, engineId = engineId)
        store.precomputeAllSuggestions(engineId)
        val initialVisible = store.loadVisiblePeopleCached(engineId)
        val personA = initialVisible.first { it.faceCount == 3 }
        val personB = initialVisible.first { it.faceCount == 2 }

        // Rename personA: RAM cache must stay fresh and reflect new name immediately
        store.renamePerson(personA.id, "Alice")
        assertTrue(store.isVisiblePeopleCacheFresh(engineId))
        val afterRename = store.getCachedVisiblePeople(engineId)
        assertNotNull(afterRename)
        assertEquals("Alice", afterRename!!.first { it.id == personA.id }.displayName)
        val mergeAfterRename = store.getCachedMergeSuggestions(engineId)
        assertNotNull(mergeAfterRename)

        // Split 2 faces out of personA into a new person in a single atomic transaction
        val newPersonId = store.splitFacesIntoNewPerson(
            listOf("content://inst/a1" to 0, "content://inst/a2" to 0),
            "Bob",
            engineId
        )
        assertNotNull(newPersonId)
        assertNotNull(store.getCachedMergeSuggestions(engineId))
        val afterSplit = store.loadVisiblePeopleCached(engineId)
        assertEquals(1, afterSplit.first { it.id == personA.id }.faceCount)
        assertEquals(2, afterSplit.first { it.id == newPersonId }.faceCount)
        assertEquals("Bob", afterSplit.first { it.id == newPersonId }.displayName)

        // Move 1 face from Bob to personB in a single atomic transaction
        store.assignFacesToPerson(listOf("content://inst/a1" to 0), personB.id, engineId)
        assertTrue(store.isVisiblePeopleCacheFresh(engineId))
        val afterMove = store.loadVisiblePeopleCached(engineId)
        assertEquals(1, afterMove.first { it.id == newPersonId }.faceCount)
        assertEquals(3, afterMove.first { it.id == personB.id }.faceCount)
    }

    @Test
    fun hasPersistedReviewSuggestions_andWarmPersistedSuggestionsIntoMemory_workCleanly() {
        val engineId = com.amresalehin.emre.people.engine.YoloFaceConstants.ENGINE_ID
        val base = FloatArray(128) { i -> if (i == 0) 1f else 0f }
        val close = FloatArray(128) { i -> if (i == 0) 0.99f else if (i == 1) 0.14f else 0f }
        val singleton = FloatArray(128) { i -> if (i == 0) 0.92f else if (i == 1) 0.39f else 0f }

        store.replaceFacesForMedia(
            "content://warm/a1",
            listOf(RawFaceDetection(0.1f, 0.1f, 0.4f, 0.4f, 0.99f, emptyList(), base, 120f, false)),
            engineId = engineId
        )
        store.replaceFacesForMedia(
            "content://warm/a2",
            listOf(RawFaceDetection(0.1f, 0.1f, 0.4f, 0.4f, 0.99f, emptyList(), base, 120f, false)),
            engineId = engineId
        )
        store.replaceFacesForMedia(
            "content://warm/b1",
            listOf(RawFaceDetection(0.1f, 0.1f, 0.4f, 0.4f, 0.99f, emptyList(), close, 120f, false)),
            engineId = engineId
        )
        store.replaceFacesForMedia(
            "content://warm/s1",
            listOf(RawFaceDetection(0.1f, 0.1f, 0.4f, 0.4f, 0.99f, emptyList(), singleton, 120f, false)),
            engineId = engineId
        )
        store.runIncrementalClustering(distanceThreshold = 0.05, engineId = engineId)
        val people = store.loadVisiblePeopleCached(engineId)
        assertTrue(people.isNotEmpty())
        assertFalse(store.hasPersistedReviewSuggestions(engineId))

        store.precomputeAllSuggestions(engineId)
        assertTrue(store.hasPersistedReviewSuggestions(engineId))

        store.warmPersistedSuggestionsIntoMemory(engineId)
        val warmedReview = store.getCachedReviewSuggestionsForPerson(people.first().id, engineId)
        assertNotNull(warmedReview)
    }

    @Test
    fun mergePeoplePairsBatch_collapsesTransitiveChainsAndPreservesAllFaces() {
        val embA = unitVec(1f, 0f, 0f)
        val embB = unitVec(0f, 1f, 0f)
        val embC = unitVec(0f, 0f, 1f)
        store.replaceFacesForMedia("content://chain/a1", listOf(RawFaceDetection(0.1f, 0.1f, 0.4f, 0.4f, 0.95f, embedding = embA)), 1000L, engineId)
        store.replaceFacesForMedia("content://chain/a2", listOf(RawFaceDetection(0.1f, 0.1f, 0.4f, 0.4f, 0.95f, embedding = embA)), 2000L, engineId)
        store.replaceFacesForMedia("content://chain/b1", listOf(RawFaceDetection(0.1f, 0.1f, 0.4f, 0.4f, 0.95f, embedding = embB)), 3000L, engineId)
        store.replaceFacesForMedia("content://chain/b2", listOf(RawFaceDetection(0.1f, 0.1f, 0.4f, 0.4f, 0.95f, embedding = embB)), 4000L, engineId)
        store.replaceFacesForMedia("content://chain/c1", listOf(RawFaceDetection(0.1f, 0.1f, 0.4f, 0.4f, 0.95f, embedding = embC)), 5000L, engineId)
        store.replaceFacesForMedia("content://chain/c2", listOf(RawFaceDetection(0.1f, 0.1f, 0.4f, 0.4f, 0.95f, embedding = embC)), 6000L, engineId)
        store.reclusterAll(distanceThreshold = 0.20, engineId = engineId)

        val people = store.loadVisiblePeopleCached(engineId)
        assertEquals(3, people.size)
        val pA = people[0].id
        val pB = people[1].id
        val pC = people[2].id

        // Transitive chain A -> B and B -> C must collapse atomically into C without losing A's faces
        store.mergePeoplePairsBatch(listOf(pA to pB, pB to pC))
        val after = store.loadVisiblePeopleCached(engineId)
        assertEquals(1, after.size)
        assertEquals(pC, after.first().id)
        assertEquals(6, after.first().faceCount)
    }

    @Test
    fun coverPinMePetEdits_updateCacheInPlaceWithoutWipingPrecomputedSuggestions() {
        val embA = unitVec(1f, 0f)
        val embB = unitVec(0.97f, 0.24f)
        store.replaceFacesForMedia("content://inplace/a1", listOf(RawFaceDetection(0.1f, 0.1f, 0.4f, 0.4f, 0.95f, embedding = embA)), 1000L, engineId)
        store.replaceFacesForMedia("content://inplace/a2", listOf(RawFaceDetection(0.2f, 0.2f, 0.5f, 0.5f, 0.95f, embedding = embA)), 2000L, engineId)
        store.replaceFacesForMedia("content://inplace/b1", listOf(RawFaceDetection(0.1f, 0.1f, 0.4f, 0.4f, 0.95f, embedding = embB)), 3000L, engineId)
        store.replaceFacesForMedia("content://inplace/b2", listOf(RawFaceDetection(0.1f, 0.1f, 0.4f, 0.4f, 0.95f, embedding = embB)), 4000L, engineId)
        store.reclusterAll(distanceThreshold = 0.02, engineId = engineId)

        store.precomputeAllSuggestions(engineId)
        assertTrue(store.hasPersistedMergeSuggestions(engineId))
        assertTrue(store.hasPersistedReviewSuggestions(engineId))

        val pA = store.loadVisiblePeopleCached(engineId).first()
        store.setPersonCoverFace(pA.id, "content://inplace/a2", 0)
        assertTrue(store.isVisiblePeopleCacheFresh(engineId))
        assertTrue(store.hasPersistedMergeSuggestions(engineId))
        assertTrue(store.hasPersistedReviewSuggestions(engineId))
        assertEquals("content://inplace/a2", store.getCachedVisiblePeople(engineId)!!.first { it.id == pA.id }.portraitUri)

        store.setPersonPinned(pA.id, true)
        assertTrue(store.isVisiblePeopleCacheFresh(engineId))
        assertTrue(store.hasPersistedMergeSuggestions(engineId))
        assertTrue(store.getCachedVisiblePeople(engineId)!!.first { it.id == pA.id }.isPinned)

        store.setPersonAsMe(pA.id, true)
        assertTrue(store.isVisiblePeopleCacheFresh(engineId))
        assertTrue(store.hasPersistedMergeSuggestions(engineId))
        assertTrue(store.getCachedVisiblePeople(engineId)!!.first { it.id == pA.id }.isMe)

        store.setPersonIsPet(pA.id, true)
        assertTrue(store.isVisiblePeopleCacheFresh(engineId))
        assertTrue(store.hasPersistedMergeSuggestions(engineId))
        assertTrue(store.getCachedVisiblePeople(engineId)!!.first { it.id == pA.id }.isPet)
    }
    @Test
    fun mediaOnlyEventsDoNotInvalidatePeopleOrSuggestionCaches() {
        val engineId = YoloFaceConstants.ENGINE_ID
        val embA = unitVec(1f, 0f)
        val embB = unitVec(0.96f, 0.28f)
        store.replaceFacesForMedia("content://split/a1", listOf(RawFaceDetection(0.1f, 0.1f, 0.4f, 0.4f, 0.9f, embedding = embA)), 1000L, engineId)
        store.replaceFacesForMedia("content://split/a2", listOf(RawFaceDetection(0.1f, 0.1f, 0.4f, 0.4f, 0.9f, embedding = embA)), 2000L, engineId)
        store.replaceFacesForMedia("content://split/b1", listOf(RawFaceDetection(0.1f, 0.1f, 0.4f, 0.4f, 0.9f, embedding = embB)), 3000L, engineId)
        store.replaceFacesForMedia("content://split/b2", listOf(RawFaceDetection(0.1f, 0.1f, 0.4f, 0.4f, 0.9f, embedding = embB)), 4000L, engineId)
        store.reclusterAll(distanceThreshold = 0.02, engineId = engineId)
        val people = store.loadVisiblePeopleCached(engineId)
        assertTrue(people.isNotEmpty())
        store.findMergeSuggestions(engineId)
        store.findReviewSuggestionsForPerson(people.first().id, engineId)

        val peopleV = FaceStoreEvents.currentPeopleVersion()
        val membershipV = FaceStoreEvents.currentFaceMembershipVersion()

        // Unrelated media-only indexing event must NOT invalidate People or suggestion caches
        FaceStoreEvents.notifyMediaUpdated("content://split/unrelated")
        assertEquals(peopleV, FaceStoreEvents.currentPeopleVersion())
        assertEquals(membershipV, FaceStoreEvents.currentFaceMembershipVersion())
        assertTrue(store.isVisiblePeopleCacheFresh(engineId))
        assertNotNull(store.getCachedMergeSuggestions(engineId))
        assertNotNull(store.getCachedReviewSuggestionsForPerson(people.first().id, engineId))

        // Profile metadata edits advance peopleVersion but must NOT advance faceMembershipVersion
        store.renamePerson(people.first().id, "Split Verified")
        assertTrue(FaceStoreEvents.currentPeopleVersion() > peopleV)
        assertEquals(membershipV, FaceStoreEvents.currentFaceMembershipVersion())
        assertNotNull(store.getCachedMergeSuggestions(engineId))
        assertNotNull(store.getCachedReviewSuggestionsForPerson(people.first().id, engineId))
    }

    @Test
    fun heapAwareLruEvictsInactivePeopleWithoutTruncatingActivePerson() {
        val lru = HeapAwareLruMap<String, List<Int>>(
            maxEntries = 10,
            maxTotalItems = 100,
            itemCount = { it.size }
        )
        lru["p1"] = List(60) { it }
        lru["p2"] = List(60) { it }
        // Budget exceeded (120 > 100): p1 evicted, p2 retained in full
        assertNull(lru["p1"])
        assertEquals(60, lru["p2"]?.size)

        // Single person exceeding entire budget is NEVER truncated and always retained
        lru["huge"] = List(500) { it }
        assertNull(lru["p2"])
        assertEquals(500, lru["huge"]?.size)
        assertEquals(500, lru.totalCachedItems())
    }

    @Test
    fun inlineAssignment_commitsPeopleSeedsReloadsAndRescuesDeferredBorderFaces() {
        val embA = unitVec(1f, 0f, 0f)
        val embA2 = unitVec(0.995f, 0.08f, 0f)
        val embABlurry = unitVec(0.99f, 0.12f, 0f)
        val embB = unitVec(0f, 1f, 0f)

        val assigner = InlineFaceAssigner(
            distanceThreshold = 0.45,
            seeds = store.loadInlineAssignerSeeds(engineId = engineId)
        )

        // 1. Blurry face of Person A arrives first -> deferred (clusterId == null)
        val blurryDet = RawFaceDetection(
            left = 0.1f, top = 0.1f, right = 0.4f, bottom = 0.4f,
            score = 0.90f, embedding = embABlurry,
            blurValue = YoloFaceConstants.LAPLACIAN_HARD_THRESHOLD - 10f
        )
        val deferredAssigned = assigner.assignPhoto(listOf(blurryDet), creationTimeMs = 1_000L)
        assertNull(deferredAssigned.single())

        // 2. Two sharp photos of Person A + one sharp photo of Person B
        val detA1 = RawFaceDetection(0.1f, 0.1f, 0.4f, 0.4f, 0.96f, embedding = embA, blurValue = 500f)
        val detA2 = RawFaceDetection(0.1f, 0.1f, 0.4f, 0.4f, 0.96f, embedding = embA2, blurValue = 500f)
        val detB1 = RawFaceDetection(0.1f, 0.1f, 0.4f, 0.4f, 0.96f, embedding = embB, blurValue = 500f)

        val cidA1 = assigner.assignPhoto(listOf(detA1), creationTimeMs = 10_000L)
        val cidA2 = assigner.assignPhoto(listOf(detA2), creationTimeMs = 20_000L)
        val cidB1 = assigner.assignPhoto(listOf(detB1), creationTimeMs = 30_000L)
        assertEquals(cidA1.single(), cidA2.single())
        assertNotEquals(cidA1.single(), cidB1.single())

        store.commitInlineAssignedBatch(
            entries = listOf(
                FaceClusterStore.MediaFacesBatchEntry("content://inline/blurry", listOf(blurryDet), 1_000L, assignedClusterIds = deferredAssigned),
                FaceClusterStore.MediaFacesBatchEntry("content://inline/a1", listOf(detA1), 10_000L, assignedClusterIds = cidA1),
                FaceClusterStore.MediaFacesBatchEntry("content://inline/a2", listOf(detA2), 20_000L, assignedClusterIds = cidA2),
                FaceClusterStore.MediaFacesBatchEntry("content://inline/b1", listOf(detB1), 30_000L, assignedClusterIds = cidB1)
            ),
            dirtySummaries = assigner.drainDirtySummaries(),
            merges = assigner.drainPendingMerges(),
            engineId = engineId,
            hasDeferredBorderFaces = true
        )

        // Blurry face is currently unassigned (cluster_id IS NULL); Person A already visible with 2 faces
        assertEquals(1, store.unassignedFaceCount(engineId))
        val visibleBeforeRescue = store.loadVisiblePeopleCached(engineId)
        assertEquals(1, visibleBeforeRescue.size)
        assertEquals(2, visibleBeforeRescue.single().faceCount)

        // 3. Chunked deferred border rescue attaches the blurry face to Person A
        val rescued = store.runDeferredBorderRescuePass(assigner = assigner, engineId = engineId)
        assertEquals(1, rescued)
        assertEquals(0, store.unassignedFaceCount(engineId))
        assertEquals(3, store.loadVisiblePeopleCached(engineId).single().faceCount)

        // 4. Cold reload seeds from cluster_summary only (without scanning faces table)
        val reloadedSeeds = store.loadInlineAssignerSeeds(engineId = engineId)
        assertEquals(2, reloadedSeeds.size)
        assertTrue(reloadedSeeds.any { it.count == 3 })
        assertTrue(reloadedSeeds.any { it.count == 1 })
    }

    @Test
    fun inlineAssignment_persistsMicroMergeAtomicallyInDatabase() {
        val embA = unitVec(1f, 0f, 0f)
        val det1 = RawFaceDetection(0.1f, 0.1f, 0.4f, 0.4f, 0.96f, embedding = embA, blurValue = 500f)
        val det2 = RawFaceDetection(0.1f, 0.1f, 0.4f, 0.4f, 0.96f, embedding = embA, blurValue = 500f)

        // Seed two separate clusters in DB first
        store.commitInlineAssignedBatch(
            entries = listOf(
                FaceClusterStore.MediaFacesBatchEntry("content://mm/1", listOf(det1), 1_000L, assignedClusterIds = listOf("cluster_target")),
                FaceClusterStore.MediaFacesBatchEntry("content://mm/2", listOf(det2), 2_000L, assignedClusterIds = listOf("cluster_from"))
            ),
            dirtySummaries = listOf(
                InlineFaceAssigner.DirtyClusterSummary("cluster_target", embA, 1),
                InlineFaceAssigner.DirtyClusterSummary("cluster_from", embA, 1)
            ),
            engineId = engineId
        )

        // Commit a micro-merge folding cluster_from -> cluster_target
        store.commitInlineAssignedBatch(
            entries = emptyList(),
            dirtySummaries = listOf(InlineFaceAssigner.DirtyClusterSummary("cluster_target", embA, 2)),
            merges = listOf(InlineFaceAssigner.ClusterMerge(fromClusterId = "cluster_from", intoClusterId = "cluster_target")),
            engineId = engineId
        )

        val people = store.loadVisiblePeopleCached(engineId)
        assertEquals(1, people.size)
        assertEquals(2, people.single().faceCount)
        assertEquals(
            setOf("content://mm/1", "content://mm/2"),
            store.mediaUrisForPerson(people.single().id)
        )
    }

    @Test
    fun streamingReclusterAll_preservesNamedLockedPeopleAndRespectsSamePhotoExclusion() {
        val embAlice = unitVec(1f, 0f, 0f)
        val embBob = unitVec(0f, 1f, 0f)

        store.replaceFacesForMedia("content://recl/a1", listOf(RawFaceDetection(0.1f, 0.1f, 0.4f, 0.4f, 0.96f, embedding = embAlice, blurValue = 500f)), 1_000L, engineId)
        store.replaceFacesForMedia("content://recl/a2", listOf(RawFaceDetection(0.1f, 0.1f, 0.4f, 0.4f, 0.96f, embedding = embAlice, blurValue = 500f)), 2_000L, engineId)
        store.replaceFacesForMedia(
            "content://recl/group",
            listOf(
                RawFaceDetection(0.05f, 0.1f, 0.35f, 0.4f, 0.96f, embedding = embBob, blurValue = 500f),
                RawFaceDetection(0.55f, 0.1f, 0.85f, 0.4f, 0.96f, embedding = embBob, blurValue = 500f)
            ),
            5_000L,
            engineId
        )

        store.reclusterAll(distanceThreshold = 0.25, engineId = engineId)
        val aliceId = store.facesForMedia("content://recl/a1", engineId).first().personId!!
        store.renamePerson(aliceId, "Alice")

        // Re-running streaming reclusterAll must preserve Alice's ID & name and keep same-photo faces separate
        store.reclusterAll(distanceThreshold = 0.25, engineId = engineId)
        val aliceAfter = store.loadVisiblePeopleCached(engineId).firstOrNull { it.id == aliceId }
        assertNotNull(aliceAfter)
        assertEquals("Alice", aliceAfter!!.displayName)
        assertEquals(2, aliceAfter.faceCount)

        val groupFaces = store.facesForMedia("content://recl/group", engineId)
        assertEquals(2, groupFaces.size)
        assertNotEquals(groupFaces[0].clusterId, groupFaces[1].clusterId)
    }
}

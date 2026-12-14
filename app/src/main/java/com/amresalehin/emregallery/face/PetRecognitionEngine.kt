package com.amresalehin.emregallery.face

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.RectF
import com.amresalehin.emregallery.ai.AiMediaAnalysis
import com.amresalehin.emregallery.ai.AiMetadataStore
import com.amresalehin.emregallery.semantic.ClipOnnxEngine
import com.amresalehin.emregallery.semantic.SemanticEmbeddingStore
import com.amresalehin.emregallery.semantic.SemanticIndexingSettings
import com.amresalehin.emregallery.semantic.SemanticModelManager
import com.amresalehin.emregallery.semantic.SemanticVectorMath
import java.util.Locale
import kotlin.math.sqrt

/**
 * Distinct animal species supported by automatic pet recognition.
 * Pet species clustering is strictly partitioned by species so a dog and a cat
 * are never merged into the same pet identity.
 */
enum class PetSpecies(val label: String, val displayLabel: String) {
    DOG("dog", "Dog"),
    CAT("cat", "Cat"),
    BIRD("bird", "Bird"),
    RABBIT("rabbit", "Rabbit"),
    HAMSTER("hamster", "Hamster"),
    HORSE("horse", "Horse"),
    OTHER_PET("pet", "Pet");

    companion object {
        fun fromLabel(raw: String?): PetSpecies {
            val clean = raw?.trim()?.lowercase(Locale.ROOT).orEmpty()
            return entries.firstOrNull { it.label == clean } ?: OTHER_PET
        }
    }
}

/**
 * Result of automatic animal/pet detection on a media item.
 * Explicitly separate from manual profile categorization (`is_pet` toggle on human profiles).
 */
data class PetDetection(
    val mediaUri: String,
    val petIndex: Int = 0,
    val species: PetSpecies,
    val breedHint: String = "",
    val confidence: Float,
    val detectionSource: String,
    val visualEmbedding: FloatArray,
    val bounds: RectF = RectF(0f, 0f, 1f, 1f)
) {
    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is PetDetection) return false
        return mediaUri == other.mediaUri &&
            petIndex == other.petIndex &&
            species == other.species &&
            breedHint == other.breedHint &&
            confidence == other.confidence &&
            detectionSource == other.detectionSource &&
            visualEmbedding.contentEquals(other.visualEmbedding) &&
            bounds == other.bounds
    }

    override fun hashCode(): Int {
        var result = mediaUri.hashCode()
        result = 31 * result + petIndex
        result = 31 * result + species.hashCode()
        result = 31 * result + breedHint.hashCode()
        result = 31 * result + confidence.hashCode()
        result = 31 * result + detectionSource.hashCode()
        result = 31 * result + visualEmbedding.contentHashCode()
        result = 31 * result + bounds.hashCode()
        return result
    }
}

data class PetRecognitionRunResult(
    val scannedMediaCount: Int,
    val detectedPetCount: Int,
    val petIdentityCount: Int
)

/**
 * Automatic Pet Recognition Engine.
 *
 * Unlike manual profile categorization (flipping `is_pet` on a human face cluster),
 * this engine performs genuine animal detection and pet identity clustering:
 * 1. Visual-Semantic Animal Detection: scores CLIP/SigLIP image embeddings against
 *    animal-species prototypes vs. negative human/scene prototypes.
 * 2. AI Vision Analysis Detection: extracts structured animal detections (species + breed hint)
 *    from on-device/cloud vision analyses while rejecting common idioms/false positives
 *    ("hot dog", "catwalk", "copycat", "dog-eared", "bird's eye", etc.).
 * 3. Species-Partitioned Visual Clustering: clusters detected animals within the same species
 *    using L2-normalized visual embeddings (semantic embeddings or color/texture descriptors),
 *    creating `entity_type = 'pet'` identities completely isolated from human ArcFace clusters.
 */
object PetRecognitionEngine {

    const val SOURCE_SEMANTIC_VISION = "semantic_vision"
    const val SOURCE_AI_VISION = "ai_vision"
    const val SOURCE_HYBRID = "hybrid"

    const val DEFAULT_PET_CLUSTER_DISTANCE = 0.34f
    const val MIN_SEMANTIC_PET_SCORE = 0.24f
    const val MIN_SEMANTIC_ANIMAL_MARGIN = 0.035f

    private val IDIOM_EXCLUSIONS = listOf(
        "hot dog", "hotdog", "corn dog", "corndog", "catwalk", "copycat", "catnap",
        "dog-eared", "dog ear", "underdog", "watchdog", "bird's eye", "birds eye",
        "birdseye", "early bird", "ponytail", "pony tail", "horseplay", "workhorse",
        "dark horse", "rabbit hole", "catastrophe", "catalog", "catalogue", "category",
        "caterpillar", "cathedral", "catering", "catholic", "dogma", "dogmatic"
    )

    private val SPECIES_KEYWORDS: List<Pair<PetSpecies, List<String>>> = listOf(
        PetSpecies.DOG to listOf(
            "golden retriever", "labrador", "german shepherd", "bulldog", "poodle", "beagle",
            "husky", "corgi", "dachshund", "pug", "shiba inu", "chihuahua", "rottweiler",
            "doberman", "pomeranian", "border collie", "dalmatian", "boxer dog", "terrier",
            "spaniel", "retriever", "puppy", "puppies", "dog", "dogs", "canine", "hound"
        ),
        PetSpecies.CAT to listOf(
            "siamese cat", "persian cat", "maine coon", "bengal cat", "ragdoll cat",
            "british shorthair", "tabby cat", "calico cat", "tuxedo cat", "sphynx",
            "kitten", "kittens", "kitty", "cat", "cats", "feline", "tabby"
        ),
        PetSpecies.BIRD to listOf(
            "parrot", "parakeet", "budgie", "cockatiel", "macaw", "canary", "lovebird",
            "cockatoo", "finch", "pet bird", "bird"
        ),
        PetSpecies.RABBIT to listOf(
            "rabbit", "rabbits", "bunny", "bunnies", "holland lop", "cottontail"
        ),
        PetSpecies.HAMSTER to listOf(
            "hamster", "guinea pig", "gerbil", "chinchilla", "ferret"
        ),
        PetSpecies.HORSE to listOf(
            "horse", "horses", "pony", "ponies", "mare", "stallion", "foal"
        ),
        PetSpecies.OTHER_PET to listOf(
            "pet turtle", "tortoise", "goldfish", "betta fish", "pet lizard", "gecko", "hedgehog", "pet"
        )
    )

    private val SEMANTIC_SPECIES_PROMPTS: Map<PetSpecies, String> = mapOf(
        PetSpecies.DOG to "a close-up photo of a pet dog or puppy",
        PetSpecies.CAT to "a close-up photo of a pet cat or kitten",
        PetSpecies.BIRD to "a photo of a pet parrot or bird",
        PetSpecies.RABBIT to "a photo of a pet rabbit or bunny",
        PetSpecies.HORSE to "a photo of a horse or pony"
    )

    private val SEMANTIC_NEGATIVE_PROMPTS: List<String> = listOf(
        "a portrait photo of a human person",
        "a document screenshot or text page",
        "a landscape building or food photo without animals"
    )

    /**
     * Pure, deterministic animal detector from AI vision metadata (tags, title, description, collections).
     * Rejects idiomatic false positives ("hot dog", "catwalk", etc.) and extracts species + breed hint.
     */
    fun detectFromAiAnalysis(
        analysis: AiMediaAnalysis,
        visualEmbedding: FloatArray? = null
    ): PetDetection? {
        if (!analysis.isCompleted) return null

        val rawText = buildString {
            append(analysis.title).append(' ')
            append(analysis.description).append(' ')
            append(analysis.suggestedCollection).append(' ')
            analysis.suggestedCollections.forEach { append(it).append(' ') }
            analysis.tags.forEach { append(it).append(' ') }
        }.lowercase(Locale.ROOT)

        if (rawText.isBlank()) return null

        var sanitized = rawText
        for (idiom in IDIOM_EXCLUSIONS) {
            sanitized = sanitized.replace(idiom, " ")
        }

        val normalizedTags = analysis.tags.map { it.trim().lowercase(Locale.ROOT) }
        var matchedSpecies: PetSpecies? = null
        var matchedBreedHint = ""
        var confidence = 0f

        for ((species, keywords) in SPECIES_KEYWORDS) {
            for (keyword in keywords) {
                val pattern = Regex("\\b${Regex.escape(keyword)}\\b")
                val inTag = normalizedTags.any { tag ->
                    val cleanTag = IDIOM_EXCLUSIONS.fold(tag) { acc, idiom -> acc.replace(idiom, " ") }
                    pattern.containsMatchIn(cleanTag)
                }
                val inText = pattern.containsMatchIn(sanitized)
                if (inTag || inText) {
                    matchedSpecies = species
                    // More specific breed/species keywords are listed first in SPECIES_KEYWORDS.
                    matchedBreedHint = if (keyword != species.label && keyword != "${species.label}s" && keyword != "pet") {
                        keyword
                    } else {
                        ""
                    }
                    confidence = when {
                        inTag && matchedBreedHint.isNotEmpty() -> 0.92f
                        inTag -> 0.85f
                        matchedBreedHint.isNotEmpty() -> 0.80f
                        species != PetSpecies.OTHER_PET -> 0.72f
                        else -> 0.58f
                    }
                    break
                }
            }
            if (matchedSpecies != null) break
        }

        val species = matchedSpecies ?: return null
        val emb = visualEmbedding?.takeIf { it.isNotEmpty() }
            ?.let { FaceClusterStore.normalize(it) }
            ?: syntheticSpeciesTextSignature(species, matchedBreedHint)

        return PetDetection(
            mediaUri = analysis.mediaUri,
            petIndex = 0,
            species = species,
            breedHint = matchedBreedHint,
            confidence = confidence,
            detectionSource = SOURCE_AI_VISION,
            visualEmbedding = emb
        )
    }

    /**
     * Pure, deterministic zero-shot animal detector from a visual-semantic image embedding
     * compared against species text prototypes and negative non-animal prototypes.
     */
    fun detectFromSemanticEmbedding(
        mediaUri: String,
        imageEmbedding: FloatArray,
        speciesPrototypes: Map<PetSpecies, FloatArray>,
        negativePrototypes: List<FloatArray>,
        minScore: Float = MIN_SEMANTIC_PET_SCORE,
        minMargin: Float = MIN_SEMANTIC_ANIMAL_MARGIN
    ): PetDetection? {
        if (imageEmbedding.isEmpty() || speciesPrototypes.isEmpty()) return null
        val normImage = FaceClusterStore.normalize(imageEmbedding)

        var bestSpecies: PetSpecies? = null
        var bestScore = Float.NEGATIVE_INFINITY
        for ((species, proto) in speciesPrototypes) {
            if (proto.size != normImage.size) continue
            val score = dotProduct(normImage, FaceClusterStore.normalize(proto))
            if (score > bestScore) {
                bestScore = score
                bestSpecies = species
            }
        }
        if (bestSpecies == null || bestScore < minScore) return null

        var bestNegative = Float.NEGATIVE_INFINITY
        for (neg in negativePrototypes) {
            if (neg.size != normImage.size) continue
            val score = dotProduct(normImage, FaceClusterStore.normalize(neg))
            if (score > bestNegative) bestNegative = score
        }

        if (bestNegative.isFinite() && (bestScore - bestNegative) < minMargin) {
            return null
        }

        val normalizedConfidence = ((bestScore - minScore) / (0.45f - minScore)).coerceIn(0.55f, 0.96f)
        return PetDetection(
            mediaUri = mediaUri,
            petIndex = 0,
            species = bestSpecies,
            breedHint = "",
            confidence = normalizedConfidence,
            detectionSource = SOURCE_SEMANTIC_VISION,
            visualEmbedding = normImage
        )
    }

    /**
     * Extracts a compact 48-dimensional L2-normalized color/spatial visual descriptor from a Bitmap
     * for appearance-based pet clustering when CLIP/SigLIP embeddings are unavailable.
     */
    fun extractBitmapVisualDescriptor(bitmap: Bitmap): FloatArray {
        val binsPerChannel = 4 // 4x4x4 would be 64; we use 3x16 = 48 (center + global RGB histograms)
        val descriptor = FloatArray(binsPerChannel * 3 * 2) // 24 global + 24 center-weighted
        val w = bitmap.width.coerceAtLeast(1)
        val h = bitmap.height.coerceAtLeast(1)
        val stepX = (w / 32).coerceAtLeast(1)
        val stepY = (h / 32).coerceAtLeast(1)
        val cLeft = (w * 0.2f).toInt()
        val cRight = (w * 0.8f).toInt()
        val cTop = (h * 0.2f).toInt()
        val cBottom = (h * 0.8f).toInt()

        var y = 0
        while (y < h) {
            var x = 0
            while (x < w) {
                val pixel = bitmap.getPixel(x, y)
                val rBin = (Color.red(pixel) * binsPerChannel / 256).coerceIn(0, binsPerChannel - 1)
                val gBin = (Color.green(pixel) * binsPerChannel / 256).coerceIn(0, binsPerChannel - 1)
                val bBin = (Color.blue(pixel) * binsPerChannel / 256).coerceIn(0, binsPerChannel - 1)
                descriptor[rBin] += 1f
                descriptor[binsPerChannel + gBin] += 1f
                descriptor[binsPerChannel * 2 + bBin] += 1f
                if (x in cLeft..cRight && y in cTop..cBottom) {
                    val base = binsPerChannel * 3
                    descriptor[base + rBin] += 1.5f
                    descriptor[base + binsPerChannel + gBin] += 1.5f
                    descriptor[base + binsPerChannel * 2 + bBin] += 1.5f
                }
                x += stepX
            }
            y += stepY
        }
        return FaceClusterStore.normalize(descriptor)
    }

    /**
     * Runs automatic pet recognition across [candidateUris], fusing visual-semantic animal detection
     * and AI vision analysis, and persists clustered pet identities into [store].
     */
    fun detectAndClusterPets(
        context: Context,
        store: FaceClusterStore,
        candidateUris: Collection<String>,
        engineId: String = BuffaloLFaceEngine.ENGINE_ID,
        maxClusterDistance: Float = DEFAULT_PET_CLUSTER_DISTANCE
    ): PetRecognitionRunResult {
        val uniqueUris = candidateUris.distinct()
        if (uniqueUris.isEmpty()) return PetRecognitionRunResult(0, 0, 0)

        val aiStore = runCatching { AiMetadataStore.getInstance(context) }.getOrNull()
        val aiAnalyses = HashMap<String, AiMediaAnalysis>(uniqueUris.size)
        if (aiStore != null) {
            for (uri in uniqueUris) {
                runCatching { aiStore.getAnalysis(uri) }
                    .getOrNull()
                    ?.takeIf { it.isCompleted }
                    ?.let { aiAnalyses[uri] = it }
            }
        }

        val selectedProfile = SemanticIndexingSettings.getSelectedProfile(context)
        val semanticVectors = runCatching {
            val semDb = SemanticEmbeddingStore.getInstance(context).readableDatabase
            val out = HashMap<String, FloatArray>(uniqueUris.size)
            uniqueUris.chunked(900).forEach { chunk ->
                val placeholders = chunk.joinToString(",") { "?" }
                val args = arrayOf(selectedProfile.visionModelId) + chunk.toTypedArray()
                semDb.rawQuery(
                    "SELECT media_uri, dim, embedding FROM semantic_embeddings WHERE model_id = ? AND media_uri IN ($placeholders)",
                    args
                ).use { cursor ->
                    while (cursor.moveToNext()) {
                        val uri = cursor.getString(0)
                        val dim = cursor.getInt(1)
                        val blob = cursor.getBlob(2)
                        val vec = SemanticVectorMath.fromByteArray(blob, dim)
                        if (vec != null) {
                            out[uri] = vec
                        }
                    }
                }
            }
            out
        }.getOrDefault(emptyMap())

        val semanticSpeciesPrototypes = LinkedHashMap<PetSpecies, FloatArray>()
        val semanticNegativePrototypes = mutableListOf<FloatArray>()
        if (semanticVectors.isNotEmpty() && SemanticModelManager.isInstalled(context, selectedProfile)) {
            for ((species, prompt) in SEMANTIC_SPECIES_PROMPTS) {
                runCatching { ClipOnnxEngine.encodeText(context, prompt, selectedProfile) }
                    .getOrNull()
                    ?.takeIf { it.isNotEmpty() }
                    ?.let { semanticSpeciesPrototypes[species] = it }
            }
            for (negPrompt in SEMANTIC_NEGATIVE_PROMPTS) {
                runCatching { ClipOnnxEngine.encodeText(context, negPrompt, selectedProfile) }
                    .getOrNull()
                    ?.takeIf { it.isNotEmpty() }
                    ?.let { semanticNegativePrototypes += it }
            }
        }

        val detections = mutableListOf<PetDetection>()
        for (uri in uniqueUris) {
            val semVec = semanticVectors[uri]
            val aiAnalysis = aiAnalyses[uri]

            val semDetection = if (semVec != null && semanticSpeciesPrototypes.isNotEmpty()) {
                detectFromSemanticEmbedding(
                    mediaUri = uri,
                    imageEmbedding = semVec,
                    speciesPrototypes = semanticSpeciesPrototypes,
                    negativePrototypes = semanticNegativePrototypes
                )
            } else {
                null
            }

            val aiDetection = aiAnalysis?.let { detectFromAiAnalysis(it, semVec) }

            val fused = when {
                semDetection != null && aiDetection != null -> {
                    val chosenSpecies = if (aiDetection.species != PetSpecies.OTHER_PET) aiDetection.species else semDetection.species
                    val boostedConfidence = maxOf(semDetection.confidence, aiDetection.confidence)
                        .let { if (semDetection.species == aiDetection.species) (it + 0.06f).coerceAtMost(0.99f) else it }
                    PetDetection(
                        mediaUri = uri,
                        petIndex = 0,
                        species = chosenSpecies,
                        breedHint = aiDetection.breedHint,
                        confidence = boostedConfidence,
                        detectionSource = SOURCE_HYBRID,
                        visualEmbedding = semDetection.visualEmbedding,
                        bounds = semDetection.bounds
                    )
                }
                semDetection != null -> semDetection
                aiDetection != null -> aiDetection
                else -> null
            }

            if (fused != null) {
                detections += fused
            }
        }

        val identities = persistDetectedPets(
            store = store,
            detections = detections,
            engineId = engineId,
            maxClusterDistance = maxClusterDistance
        )
        return PetRecognitionRunResult(
            scannedMediaCount = uniqueUris.size,
            detectedPetCount = detections.size,
            petIdentityCount = identities.size
        )
    }

    /**
     * Persists and clusters [detections] into `pet_detections` and `people` (`entity_type = 'pet'`).
     * Strictly partitions by species and honors per-person `allow_recognition` privacy settings.
     */
    fun persistDetectedPets(
        store: FaceClusterStore,
        detections: List<PetDetection>,
        engineId: String = BuffaloLFaceEngine.ENGINE_ID,
        maxClusterDistance: Float = DEFAULT_PET_CLUSTER_DISTANCE
    ): Set<String> {
        if (detections.isEmpty()) return emptySet()
        val touchedPetIds = LinkedHashSet<String>()
        for (detection in detections) {
            val personId = store.addOrClusterPetDetection(
                detection = detection,
                engineId = engineId,
                maxDistance = maxClusterDistance
            )
            if (!personId.isNullOrBlank()) {
                touchedPetIds += personId
            }
        }
        return touchedPetIds
    }

    private fun syntheticSpeciesTextSignature(species: PetSpecies, breedHint: String): FloatArray {
        val vec = FloatArray(32)
        val speciesSlot = (species.ordinal * 4) % vec.size
        for (i in 0 until 4) {
            vec[(speciesSlot + i) % vec.size] = 1.0f
        }
        if (breedHint.isNotBlank()) {
            val hash = breedHint.lowercase(Locale.ROOT).hashCode()
            for (i in 0 until 8) {
                val idx = ((hash ushr (i * 3)) and 31)
                vec[idx] += 0.45f
            }
        }
        return FaceClusterStore.normalize(vec)
    }

    private fun dotProduct(a: FloatArray, b: FloatArray): Float {
        var sum = 0f
        val len = minOf(a.size, b.size)
        for (i in 0 until len) sum += a[i] * b[i]
        return sum
    }
}

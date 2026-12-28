package com.amresalehin.emregallery.ai.embeddings

import com.amresalehin.emregallery.ai.constellation.*

enum class SemanticTokenizerType {
    CLIP_BPE,
    WORDPIECE,
    HUGGINGFACE_JSON
}

/**
 * Selectable on-device semantic search model tiers.
 *
 * - [FAST]: Lightweight English-focused CLIP ViT-B/32 + all-MiniLM-L6-v2 (~178 MB).
 * - [ACCURATE_MULTILINGUAL]: High-resolution Google SigLIP 2 Base (384x384, patch16, 768-dim,
 *   natively multilingual) + Multilingual-E5-Base (768-dim, 512 tokens, 100+ languages) (~685 MB).
 */
enum class SemanticModelProfile(
    val id: String,
    val shortLabel: String,
    val displayName: String,
    val sizeLabel: String,
    val modelSubdir: String,
    val visionModelId: String,
    val knowledgeModelId: String,
    val visionModelFilename: String,
    val textModelFilename: String,
    val visionTokenizerType: SemanticTokenizerType,
    val knowledgeModelFilename: String,
    val knowledgeTokenizerType: SemanticTokenizerType,
    val imageSize: Int,
    val centerCropImage: Boolean,
    val imageMean: FloatArray,
    val imageStd: FloatArray,
    val visionEmbeddingDim: Int,
    val visionMaxTokens: Int,
    val visionMinSimilarity: Float,
    val visionMaxExpectedSimilarity: Float,
    val usePhotoPromptTemplate: Boolean,
    val knowledgeEmbeddingDim: Int,
    val knowledgeMaxTokens: Int,
    val chunkWordLimit: Int,
    val chunkWordOverlap: Int,
    val knowledgeMinSimilarity: Float,
    val knowledgeMaxExpectedSimilarity: Float,
    val knowledgeQueryPrefix: String,
    val knowledgePassagePrefix: String,
    val estimatedTotalBytes: Long,
    val minFreeSpaceBytes: Long,
    val artifacts: List<SemanticModelArtifact>
) {
    FAST(
        id = "fast",
        shortLabel = "Fast",
        displayName = "CLIP B/32 + MiniLM",
        sizeLabel = "178 MB",
        modelSubdir = SemanticSearchConstants.MODEL_SUBDIR,
        visionModelId = SemanticSearchConstants.MODEL_ID,
        knowledgeModelId = SemanticSearchConstants.KNOWLEDGE_MODEL_ID,
        visionModelFilename = SemanticSearchConstants.VISION_MODEL_FILENAME,
        textModelFilename = SemanticSearchConstants.TEXT_MODEL_FILENAME,
        visionTokenizerType = SemanticTokenizerType.CLIP_BPE,
        knowledgeModelFilename = SemanticSearchConstants.KNOWLEDGE_MODEL_FILENAME,
        knowledgeTokenizerType = SemanticTokenizerType.WORDPIECE,
        imageSize = SemanticSearchConstants.IMAGE_SIZE,
        centerCropImage = true,
        imageMean = SemanticSearchConstants.IMAGE_MEAN,
        imageStd = SemanticSearchConstants.IMAGE_STD,
        visionEmbeddingDim = SemanticSearchConstants.EMBEDDING_DIM,
        visionMaxTokens = SemanticSearchConstants.MAX_TEXT_TOKENS,
        visionMinSimilarity = SemanticSearchConstants.DEFAULT_MIN_SIMILARITY,
        visionMaxExpectedSimilarity = 0.36f,
        usePhotoPromptTemplate = true,
        knowledgeEmbeddingDim = SemanticSearchConstants.KNOWLEDGE_EMBEDDING_DIM,
        knowledgeMaxTokens = SemanticSearchConstants.KNOWLEDGE_MAX_TOKENS,
        chunkWordLimit = 150,
        chunkWordOverlap = 25,
        knowledgeMinSimilarity = SemanticSearchConstants.KNOWLEDGE_MIN_SIMILARITY,
        knowledgeMaxExpectedSimilarity = 0.72f,
        knowledgeQueryPrefix = "",
        knowledgePassagePrefix = "",
        estimatedTotalBytes = SemanticSearchConstants.ESTIMATED_TOTAL_BYTES,
        minFreeSpaceBytes = SemanticSearchConstants.MIN_FREE_SPACE_BYTES,
        artifacts = listOf(
            SemanticModelArtifact(
                filename = SemanticSearchConstants.VISION_MODEL_FILENAME,
                expectedMinBytes = 60_000_000L,
                downloadUrl = SemanticSearchConstants.VISION_MODEL_URL
            ),
            SemanticModelArtifact(
                filename = SemanticSearchConstants.TEXT_MODEL_FILENAME,
                expectedMinBytes = 40_000_000L,
                downloadUrl = SemanticSearchConstants.TEXT_MODEL_URL
            ),
            SemanticModelArtifact(
                filename = SemanticSearchConstants.VOCAB_FILENAME,
                expectedMinBytes = 400_000L,
                downloadUrl = SemanticSearchConstants.VOCAB_URL
            ),
            SemanticModelArtifact(
                filename = SemanticSearchConstants.MERGES_FILENAME,
                expectedMinBytes = 300_000L,
                downloadUrl = SemanticSearchConstants.MERGES_URL
            ),
            SemanticModelArtifact(
                filename = SemanticSearchConstants.KNOWLEDGE_MODEL_FILENAME,
                expectedMinBytes = 15_000_000L,
                downloadUrl = SemanticSearchConstants.KNOWLEDGE_MODEL_URL
            ),
            SemanticModelArtifact(
                filename = SemanticSearchConstants.KNOWLEDGE_VOCAB_FILENAME,
                expectedMinBytes = 150_000L,
                downloadUrl = SemanticSearchConstants.KNOWLEDGE_VOCAB_URL
            )
        )
    ),
    ACCURATE_MULTILINGUAL(
        id = "accurate_multilingual",
        shortLabel = "Accurate ML",
        displayName = "SigLIP 2 384 + E5 Multilingual",
        sizeLabel = "685 MB",
        modelSubdir = "models/semantic_siglip2_384_e5_base",
        visionModelId = "siglip2-base-patch16-384-q8",
        knowledgeModelId = "multilingual-e5-base-q8",
        visionModelFilename = "siglip2_vision_model_quantized.onnx",
        textModelFilename = "siglip2_text_model_quantized.onnx",
        visionTokenizerType = SemanticTokenizerType.HUGGINGFACE_JSON,
        knowledgeModelFilename = "multilingual_e5_base_quantized.onnx",
        knowledgeTokenizerType = SemanticTokenizerType.HUGGINGFACE_JSON,
        imageSize = 384,
        centerCropImage = false,
        imageMean = floatArrayOf(0.5f, 0.5f, 0.5f),
        imageStd = floatArrayOf(0.5f, 0.5f, 0.5f),
        visionEmbeddingDim = 768,
        visionMaxTokens = 64,
        visionMinSimilarity = 0.10f,
        visionMaxExpectedSimilarity = 0.24f,
        usePhotoPromptTemplate = false,
        knowledgeEmbeddingDim = 768,
        knowledgeMaxTokens = 512,
        chunkWordLimit = 300,
        chunkWordOverlap = 40,
        knowledgeMinSimilarity = 0.81f,
        knowledgeMaxExpectedSimilarity = 0.93f,
        knowledgeQueryPrefix = "query: ",
        knowledgePassagePrefix = "passage: ",
        estimatedTotalBytes = 685L * 1024L * 1024L,
        minFreeSpaceBytes = 850L * 1024L * 1024L,
        artifacts = listOf(
            SemanticModelArtifact(
                filename = "siglip2_vision_model_quantized.onnx",
                expectedMinBytes = 60_000_000L,
                downloadUrl = "https://huggingface.co/onnx-community/siglip2-base-patch16-384-ONNX/resolve/main/onnx/vision_model_quantized.onnx",
                fallbackUrls = listOf(
                    "https://huggingface.co/onnx-community/siglip2-base-patch16-384-ONNX/resolve/main/onnx/vision_model_int8.onnx"
                )
            ),
            SemanticModelArtifact(
                filename = "siglip2_text_model_quantized.onnx",
                expectedMinBytes = 100_000_000L,
                downloadUrl = "https://huggingface.co/onnx-community/siglip2-base-patch16-384-ONNX/resolve/main/onnx/text_model_quantized.onnx",
                fallbackUrls = listOf(
                    "https://huggingface.co/onnx-community/siglip2-base-patch16-384-ONNX/resolve/main/onnx/text_model_int8.onnx"
                )
            ),
            SemanticModelArtifact(
                filename = "siglip2_tokenizer.json",
                expectedMinBytes = 10_000_000L,
                downloadUrl = "https://huggingface.co/onnx-community/siglip2-base-patch16-384-ONNX/resolve/main/tokenizer.json"
            ),
            SemanticModelArtifact(
                filename = "multilingual_e5_base_quantized.onnx",
                expectedMinBytes = 180_000_000L,
                downloadUrl = "https://huggingface.co/Xenova/multilingual-e5-base/resolve/main/onnx/model_quantized.onnx",
                fallbackUrls = listOf(
                    "https://huggingface.co/Xenova/multilingual-e5-base/resolve/main/onnx/model_int8.onnx"
                )
            ),
            SemanticModelArtifact(
                filename = "multilingual_e5_tokenizer.json",
                expectedMinBytes = 2_000_000L,
                downloadUrl = "https://huggingface.co/Xenova/multilingual-e5-base/resolve/main/tokenizer.json"
            )
        )
    );

    val visionTokenizerFilename: String
        get() = when (this) {
            FAST -> SemanticSearchConstants.VOCAB_FILENAME
            ACCURATE_MULTILINGUAL -> "siglip2_tokenizer.json"
        }

    val knowledgeTokenizerFilename: String
        get() = when (this) {
            FAST -> SemanticSearchConstants.KNOWLEDGE_VOCAB_FILENAME
            ACCURATE_MULTILINGUAL -> "multilingual_e5_tokenizer.json"
        }

    companion object {
        fun fromId(id: String?): SemanticModelProfile? =
            entries.firstOrNull { it.id == id }
    }
}

package com.amresalehin.emregallery.semantic

/**
 * Constants and model artifact metadata for on-device CLIP ViT-B/32 visual semantic search.
 * Models are stored in an isolated private directory separate from Face and OCR VLM weights.
 */
object SemanticSearchConstants {
    const val MODEL_ID = "clip-vit-base-patch32-q8"
    const val MODEL_DISPLAY_NAME = "CLIP ViT-B/32"
    const val MODEL_SUBDIR = "models/semantic_clip_vit_b32"

    const val VISION_MODEL_FILENAME = "vision_model_quantized.onnx"
    const val TEXT_MODEL_FILENAME = "text_model_quantized.onnx"
    const val VOCAB_FILENAME = "vocab.json"
    const val MERGES_FILENAME = "merges.txt"

    const val VISION_MODEL_URL =
        "https://huggingface.co/Xenova/clip-vit-base-patch32/resolve/main/onnx/vision_model_quantized.onnx"
    const val TEXT_MODEL_URL =
        "https://huggingface.co/Xenova/clip-vit-base-patch32/resolve/main/onnx/text_model_quantized.onnx"
    const val VOCAB_URL =
        "https://huggingface.co/Xenova/clip-vit-base-patch32/resolve/main/vocab.json"
    const val MERGES_URL =
        "https://huggingface.co/Xenova/clip-vit-base-patch32/resolve/main/merges.txt"

    const val ESTIMATED_TOTAL_BYTES = 155L * 1024L * 1024L
    const val MIN_FREE_SPACE_BYTES = 210L * 1024L * 1024L

    const val IMAGE_SIZE = 224
    const val EMBEDDING_DIM = 512
    const val MAX_TEXT_TOKENS = 77

    // OpenAI CLIP RGB normalization constants
    val IMAGE_MEAN = floatArrayOf(0.48145466f, 0.4578275f, 0.40821073f)
    val IMAGE_STD = floatArrayOf(0.26862954f, 0.26130258f, 0.27577711f)

    /**
     * Minimum cosine similarity threshold for CLIP ViT-B/32 text-to-image retrieval.
     * Standard zero-shot CLIP cosine scores for positive matches sit around 0.21–0.36.
     */
    const val DEFAULT_MIN_SIMILARITY = 0.21f
    const val DEFAULT_MAX_RESULTS = 250
}

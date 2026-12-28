package com.amresalehin.emregallery.ai.chat

import com.amresalehin.emregallery.ai.client.*

/**
 * Privacy classification level for prompts and tool payloads, ported from PoLang's
 * `PrivacyGuard` and extended for Emre's Vault, Face Recognition, and EXIF domains.
 */
enum class EmrePrivacyLevel {
    /** General query with no raw biometric, credential, or coordinate payload. */
    PUBLIC,

    /** Mentions personal photos, OCR text, or vault notes; safe for cloud under BALANCED/PERMISSIVE. */
    SENSITIVE,

    /** Contains raw coordinates, face landmarks/embeddings, or secrets; prefer local GGUF or redact. */
    RESTRICTED
}

enum class EmrePrivacyPolicyMode {
    /** Route RESTRICTED and SENSITIVE locally when a local model is installed. */
    STRICT,

    /** Route only RESTRICTED locally when available; allow SENSITIVE to configured cloud. */
    BALANCED,

    /** Always allow configured cloud (still offers redaction helper). */
    PERMISSIVE
}

/**
 * Runtime privacy classifier and routing guard for Ask Emre.
 */
class EmrePrivacyGuard(
    private var policyMode: EmrePrivacyPolicyMode = EmrePrivacyPolicyMode.BALANCED
) {
    fun updatePolicy(mode: EmrePrivacyPolicyMode) {
        policyMode = mode
    }

    fun classify(input: String): EmrePrivacyLevel {
        val trimmed = input.trim()
        if (trimmed.isEmpty()) return EmrePrivacyLevel.PUBLIC

        if (COORDINATE_PATTERN.containsMatchIn(trimmed) ||
            SECRET_TOKEN_PATTERN.containsMatchIn(trimmed) ||
            RESTRICTED_KEYWORDS.any { trimmed.contains(it, ignoreCase = true) }
        ) {
            return EmrePrivacyLevel.RESTRICTED
        }

        if (SENSITIVE_KEYWORDS.any { trimmed.contains(it, ignoreCase = true) }) {
            return EmrePrivacyLevel.SENSITIVE
        }

        return EmrePrivacyLevel.PUBLIC
    }

    /**
     * Returns `true` if this input should stay on-device (via `LlamaCppBridge`) rather than
     * calling a remote cloud LLM endpoint.
     */
    fun shouldPreferLocalExecution(input: String, hasLocalModel: Boolean): Boolean {
        if (!hasLocalModel) return false
        return when (policyMode) {
            EmrePrivacyPolicyMode.PERMISSIVE -> false
            EmrePrivacyPolicyMode.BALANCED -> classify(input) == EmrePrivacyLevel.RESTRICTED
            EmrePrivacyPolicyMode.STRICT -> classify(input) != EmrePrivacyLevel.PUBLIC
        }
    }

    /**
     * Redacts obvious API keys/bearer tokens and raw GPS coordinates before sending to a cloud endpoint.
     */
    fun redactRestrictedTokens(text: String): String {
        return text
            .replace(SECRET_TOKEN_PATTERN, "[REDACTED_SECRET]")
            .replace(EXACT_GPS_PATTERN, "[REDACTED_COORDINATES]")
    }

    companion object {
        // Bare integer pixel coordinates ("120,340") or decimal GPS coordinates ("22.5280, 88.3650")
        private val COORDINATE_PATTERN = Regex("""^\s*-?\d+(?:\.\d+)?\s*,\s*-?\d+(?:\.\d+)?\s*$""")
        private val EXACT_GPS_PATTERN = Regex("""\b-?(?:[1-8]?\d\.\d{4,}|90\.0{4,})\s*,\s*-?(?:1[0-7]\d\.\d{4,}|[1-9]?\d\.\d{4,}|180\.0{4,})\b""")
        private val SECRET_TOKEN_PATTERN = Regex("""\b(?:sk-[A-Za-z0-9_-]{16,}|AIza[0-9A-Za-z_-]{20,}|ghp_[A-Za-z0-9]{20,}|Bearer\s+[A-Za-z0-9._-]{20,})\b""")

        private val RESTRICTED_KEYWORDS = listOf(
            "face_embedding", "face_data", "bounding_box", "landmark", "bbox",
            "private_key", "BEGIN PRIVATE KEY", "password=", "api_key=",
            "坐标", "关键点", "人脸数据"
        )

        private val SENSITIVE_KEYWORDS = listOf(
            "my photos", "my vault", "ocr result", "face cluster", "locked folder",
            "我的照片", "人脸坐标", "OCR结果", "识别结果", "我的图片"
        )
    }
}

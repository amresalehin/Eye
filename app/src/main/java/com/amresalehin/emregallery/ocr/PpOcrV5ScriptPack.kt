package com.amresalehin.emregallery.ocr

/**
 * Downloadable script packs for PP-OCRv5 Mobile (ONNX Runtime).
 *
 * The universal text detector (~4.7 MB) and orientation classifier (~1.4 MB) are shared across
 * all packs; each pack adds a lightweight recognition model (~10–16 MB) and character dictionary.
 */
enum class PpOcrV5ScriptPack(
    val code: String,
    val title: String,
    val nativeScript: String,
    val sizeLabel: String,
    val recModelFile: String,
    val dictFile: String,
    val description: String,
    val coveredLanguages: List<String>
) {
    LATIN_CJK(
        code = "latin",
        title = "Latin / CJK (Unified)",
        nativeScript = "Aa · 中文 · 日本語",
        sizeLabel = "~16 MB",
        recModelFile = "PP-OCRv5_mobile_rec.onnx",
        dictFile = "ppocrv5_dict.txt",
        description = "Unified PP-OCRv5 default recognizer covering English, Latin scripts, Simplified/Traditional Chinese, Pinyin, and Japanese simultaneously.",
        coveredLanguages = listOf("English", "Simplified Chinese", "Traditional Chinese", "Japanese", "Spanish", "French", "German", "Portuguese")
    ),
    DEVANAGARI(
        code = "devanagari",
        title = "Devanagari",
        nativeScript = "हिन्दी · मराठी · नेपाली",
        sizeLabel = "~11 MB",
        recModelFile = "devanagari_PP-OCRv5_mobile_rec.onnx",
        dictFile = "devanagari_dict.txt",
        description = "Dedicated Indic Devanagari script pack for Hindi, Marathi, Nepali, and Sanskrit with embedded Latin numerals.",
        coveredLanguages = listOf("Hindi", "Marathi", "Nepali", "Sanskrit", "Bhojpuri", "Konkani")
    ),
    BENGALI(
        code = "bengali",
        title = "Bengali / Assamese",
        nativeScript = "বাংলা · অসমীয়া",
        sizeLabel = "~11 MB",
        recModelFile = "bengali_PP-OCRv5_mobile_rec.onnx",
        dictFile = "bengali_dict.txt",
        description = "Dedicated Bengali-Assamese script pack (not supported by Google ML Kit).",
        coveredLanguages = listOf("Bengali", "Assamese", "Bishnupriya Manipuri")
    ),
    ARABIC(
        code = "arabic",
        title = "Arabic / Urdu",
        nativeScript = "العربية · اردو · فارسی",
        sizeLabel = "~11 MB",
        recModelFile = "arabic_PP-OCRv5_mobile_rec.onnx",
        dictFile = "arabic_dict.txt",
        description = "Right-to-left Arabic, Urdu, and Persian script recognition pack.",
        coveredLanguages = listOf("Arabic", "Urdu", "Persian", "Pashto")
    ),
    TAMIL(
        code = "tamil",
        title = "Tamil",
        nativeScript = "தமிழ்",
        sizeLabel = "~10 MB",
        recModelFile = "tamil_PP-OCRv5_mobile_rec.onnx",
        dictFile = "tamil_dict.txt",
        description = "Dedicated Tamil script recognition pack.",
        coveredLanguages = listOf("Tamil")
    ),
    TELUGU(
        code = "telugu",
        title = "Telugu",
        nativeScript = "తెలుగు",
        sizeLabel = "~10 MB",
        recModelFile = "telugu_PP-OCRv5_mobile_rec.onnx",
        dictFile = "telugu_dict.txt",
        description = "Dedicated Telugu script recognition pack.",
        coveredLanguages = listOf("Telugu")
    ),
    CYRILLIC(
        code = "cyrillic",
        title = "Cyrillic",
        nativeScript = "Русский · Українська",
        sizeLabel = "~11 MB",
        recModelFile = "cyrillic_PP-OCRv5_mobile_rec.onnx",
        dictFile = "cyrillic_dict.txt",
        description = "Cyrillic script pack covering Russian, Ukrainian, Bulgarian, Serbian, and Belarusian.",
        coveredLanguages = listOf("Russian", "Ukrainian", "Bulgarian", "Serbian", "Belarusian")
    ),
    KOREAN(
        code = "korean",
        title = "Korean",
        nativeScript = "한국어",
        sizeLabel = "~12 MB",
        recModelFile = "korean_PP-OCRv5_mobile_rec.onnx",
        dictFile = "korean_dict.txt",
        description = "Dedicated Korean Hangul recognition pack with embedded Latin characters.",
        coveredLanguages = listOf("Korean")
    );

    companion object {
        val DEFAULT_SELECTION: Set<String> = setOf(LATIN_CJK.code)
        val ALL_CODES: Set<String> = entries.map { it.code }.toSet()

        fun fromCode(code: String?): PpOcrV5ScriptPack =
            entries.firstOrNull { it.code.equals(code, ignoreCase = true) } ?: LATIN_CJK

        fun resolveSelection(codes: Collection<String>?): List<PpOcrV5ScriptPack> {
            if (codes.isNullOrEmpty()) return listOf(LATIN_CJK)
            val matched = codes.mapNotNull { code ->
                entries.firstOrNull { it.code.equals(code, ignoreCase = true) }
            }.distinct()
            return matched.ifEmpty { listOf(LATIN_CJK) }
        }

        fun getDisplayLabel(codes: Collection<String>?): String {
            val resolved = resolveSelection(codes)
            return when {
                resolved.size == entries.size -> "All Packs (${entries.size})"
                resolved.size == 1 -> resolved.first().title
                else -> "${resolved.first().title} (+${resolved.size - 1})"
            }
        }
    }
}

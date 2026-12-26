package com.amresalehin.emregallery.intelligence.ocr

/**
 * Official PP-OCRv5 Mobile recognition families exported for ONNX Runtime.
 *
 * Language entries remain independent in the UI and in saved OCR results. Languages that
 * PaddleOCR assigns to the same recognizer share that model file and inference session.
 */
enum class PpOcrV5ModelFamily(
    val code: String,
    val modelName: String,
    val recModelFile: String,
    val dictFile: String,
    val repository: String,
    val nativeScript: String,
    val sizeLabel: String
) {
    CHINESE("ch", "PP-OCRv5_mobile_rec", "PP-OCRv5_mobile_rec.onnx", "ppocrv5_dict.txt",
        "PP-OCRv5_mobile_rec_onnx", "中文 · 日本語 · Aa", "~16.7 MB"),
    ENGLISH("en", "en_PP-OCRv5_mobile_rec", "en_PP-OCRv5_mobile_rec.onnx", "en_dict.txt",
        "en_PP-OCRv5_mobile_rec_onnx", "Aa", "~7.9 MB"),
    LATIN("latin", "latin_PP-OCRv5_mobile_rec", "latin_PP-OCRv5_mobile_rec.onnx", "latin_dict.txt",
        "latin_PP-OCRv5_mobile_rec_onnx", "Aa", "~8 MB"),
    KOREAN("korean", "korean_PP-OCRv5_mobile_rec", "korean_PP-OCRv5_mobile_rec.onnx", "korean_dict.txt",
        "korean_PP-OCRv5_mobile_rec_onnx", "한국어", "~8 MB"),
    EAST_SLAVIC("eslav", "eslav_PP-OCRv5_mobile_rec", "eslav_PP-OCRv5_mobile_rec.onnx", "eslav_dict.txt",
        "eslav_PP-OCRv5_mobile_rec_onnx", "Русский · Українська", "~8 MB"),
    THAI("th", "th_PP-OCRv5_mobile_rec", "th_PP-OCRv5_mobile_rec.onnx", "th_dict.txt",
        "th_PP-OCRv5_mobile_rec_onnx", "ไทย", "~8 MB"),
    GREEK("el", "el_PP-OCRv5_mobile_rec", "el_PP-OCRv5_mobile_rec.onnx", "el_dict.txt",
        "el_PP-OCRv5_mobile_rec_onnx", "Ελληνικά", "~8 MB"),
    CYRILLIC("cyrillic", "cyrillic_PP-OCRv5_mobile_rec", "cyrillic_PP-OCRv5_mobile_rec.onnx", "cyrillic_dict.txt",
        "cyrillic_PP-OCRv5_mobile_rec_onnx", "Кириллица", "~8 MB"),
    ARABIC("arabic", "arabic_PP-OCRv5_mobile_rec", "arabic_PP-OCRv5_mobile_rec.onnx", "arabic_dict.txt",
        "arabic_PP-OCRv5_mobile_rec_onnx", "العربية · اردو", "~8 MB"),
    DEVANAGARI("devanagari", "devanagari_PP-OCRv5_mobile_rec", "devanagari_PP-OCRv5_mobile_rec.onnx", "devanagari_dict.txt",
        "devanagari_PP-OCRv5_mobile_rec_onnx", "हिन्दी · मराठी · नेपाली", "~8 MB"),
    TAMIL("ta", "ta_PP-OCRv5_mobile_rec", "ta_PP-OCRv5_mobile_rec.onnx", "ta_dict.txt",
        "ta_PP-OCRv5_mobile_rec_onnx", "தமிழ்", "~8 MB"),
    TELUGU("te", "te_PP-OCRv5_mobile_rec", "te_PP-OCRv5_mobile_rec.onnx", "te_dict.txt",
        "te_PP-OCRv5_mobile_rec_onnx", "తెలుగు", "~8 MB");

    companion object {
        fun fromCode(code: String): PpOcrV5ModelFamily? =
            entries.firstOrNull { it.code.equals(code, ignoreCase = true) }
    }
}

/**
 * The complete language/code catalogue from PaddleOCR's PP-OCRv5 multilingual documentation.
 *
 * This enum deliberately models each language as a separate option. [modelFamily] is only an
 * implementation detail used to share the upstream recognizer where the official model table
 * maps multiple languages to one model.
 */
enum class PpOcrV5ScriptPack(
    val code: String,
    val title: String,
    val modelFamily: PpOcrV5ModelFamily
) {
    CHINESE("ch", "Chinese", PpOcrV5ModelFamily.CHINESE),
    ENGLISH("en", "English", PpOcrV5ModelFamily.ENGLISH),
    FRENCH("fr", "French", PpOcrV5ModelFamily.LATIN),
    GERMAN("de", "German", PpOcrV5ModelFamily.LATIN),
    JAPANESE("japan", "Japanese", PpOcrV5ModelFamily.CHINESE),
    KOREAN("korean", "Korean", PpOcrV5ModelFamily.KOREAN),
    TRADITIONAL_CHINESE("chinese_cht", "Traditional Chinese", PpOcrV5ModelFamily.CHINESE),
    AFRIKAANS("af", "Afrikaans", PpOcrV5ModelFamily.LATIN),
    ITALIAN("it", "Italian", PpOcrV5ModelFamily.LATIN),
    SPANISH("es", "Spanish", PpOcrV5ModelFamily.LATIN),
    BOSNIAN("bs", "Bosnian", PpOcrV5ModelFamily.LATIN),
    PORTUGUESE("pt", "Portuguese", PpOcrV5ModelFamily.LATIN),
    CZECH("cs", "Czech", PpOcrV5ModelFamily.LATIN),
    WELSH("cy", "Welsh", PpOcrV5ModelFamily.LATIN),
    DANISH("da", "Danish", PpOcrV5ModelFamily.LATIN),
    ESTONIAN("et", "Estonian", PpOcrV5ModelFamily.LATIN),
    IRISH("ga", "Irish", PpOcrV5ModelFamily.LATIN),
    CROATIAN("hr", "Croatian", PpOcrV5ModelFamily.LATIN),
    UZBEK("uz", "Uzbek", PpOcrV5ModelFamily.LATIN),
    RUSSIAN("ru", "Russian", PpOcrV5ModelFamily.EAST_SLAVIC),
    BELARUSIAN("be", "Belarusian", PpOcrV5ModelFamily.EAST_SLAVIC),
    UKRAINIAN("uk", "Ukrainian", PpOcrV5ModelFamily.EAST_SLAVIC),
    GREEK("el", "Greek", PpOcrV5ModelFamily.GREEK),
    KURDISH("ku", "Kurdish", PpOcrV5ModelFamily.LATIN),
    MALTESE("mt", "Maltese", PpOcrV5ModelFamily.LATIN),
    ROMANIAN("ro", "Romanian", PpOcrV5ModelFamily.LATIN),
    FINNISH("fi", "Finnish", PpOcrV5ModelFamily.LATIN),
    GALICIAN("gl", "Galician", PpOcrV5ModelFamily.LATIN),
    ROMANSH("rm", "Romansh", PpOcrV5ModelFamily.LATIN),
    QUECHUA("qu", "Quechua", PpOcrV5ModelFamily.LATIN),
    SERBIAN_CYRILLIC("rs_cyrillic", "Serbian (Cyrillic)", PpOcrV5ModelFamily.CYRILLIC),
    MONGOLIAN("mn", "Mongolian", PpOcrV5ModelFamily.CYRILLIC),
    ABKHAZ("ab", "Abkhaz", PpOcrV5ModelFamily.CYRILLIC),
    ADYGHE("ady", "Adyghe", PpOcrV5ModelFamily.CYRILLIC),
    KABARDIAN("kbd", "Kabardian", PpOcrV5ModelFamily.CYRILLIC),
    AVAR("av", "Avar", PpOcrV5ModelFamily.CYRILLIC),
    DARGWA("dar", "Dargwa", PpOcrV5ModelFamily.CYRILLIC),
    INGUSH("inh", "Ingush", PpOcrV5ModelFamily.CYRILLIC),
    CHECHEN("ce", "Chechen", PpOcrV5ModelFamily.CYRILLIC),
    LAK("lki", "Lak", PpOcrV5ModelFamily.CYRILLIC),
    LEZGIAN("lez", "Lezgian", PpOcrV5ModelFamily.CYRILLIC),
    TABASARAN("tab", "Tabasaran", PpOcrV5ModelFamily.CYRILLIC),
    KAZAKH("kk", "Kazakh", PpOcrV5ModelFamily.CYRILLIC),
    KYRGYZ("ky", "Kyrgyz", PpOcrV5ModelFamily.CYRILLIC),
    TAJIK("tg", "Tajik", PpOcrV5ModelFamily.CYRILLIC),
    MACEDONIAN("mk", "Macedonian", PpOcrV5ModelFamily.CYRILLIC),
    TATAR("tt", "Tatar", PpOcrV5ModelFamily.CYRILLIC),
    CHUVASH("cv", "Chuvash", PpOcrV5ModelFamily.CYRILLIC),
    BASHKIR("ba", "Bashkir", PpOcrV5ModelFamily.CYRILLIC),
    MARI("mhr", "Mari", PpOcrV5ModelFamily.CYRILLIC),
    MOLDOVAN("mo", "Moldovan", PpOcrV5ModelFamily.CYRILLIC),
    UDMURT("udm", "Udmurt", PpOcrV5ModelFamily.CYRILLIC),
    KOMI("kv", "Komi", PpOcrV5ModelFamily.CYRILLIC),
    OSSETIAN("os", "Ossetian", PpOcrV5ModelFamily.CYRILLIC),
    BURIAT("bua", "Buriat", PpOcrV5ModelFamily.CYRILLIC),
    KALMYK("xal", "Kalmyk", PpOcrV5ModelFamily.CYRILLIC),
    TUVINIAN("tyv", "Tuvinian", PpOcrV5ModelFamily.CYRILLIC),
    SAKHA("sah", "Sakha", PpOcrV5ModelFamily.CYRILLIC),
    KARAKALPAK("kaa", "Karakalpak", PpOcrV5ModelFamily.CYRILLIC),
    ARABIC("ar", "Arabic", PpOcrV5ModelFamily.ARABIC),
    PERSIAN("fa", "Persian", PpOcrV5ModelFamily.ARABIC),
    UYGHUR("ug", "Uyghur", PpOcrV5ModelFamily.ARABIC),
    URDU("ur", "Urdu", PpOcrV5ModelFamily.ARABIC),
    PASHTO("ps", "Pashto", PpOcrV5ModelFamily.ARABIC),
    SINDHI("sd", "Sindhi", PpOcrV5ModelFamily.ARABIC),
    BALOCHI("bal", "Balochi", PpOcrV5ModelFamily.ARABIC),
    HINDI("hi", "Hindi", PpOcrV5ModelFamily.DEVANAGARI),
    MARATHI("mr", "Marathi", PpOcrV5ModelFamily.DEVANAGARI),
    NEPALI("ne", "Nepali", PpOcrV5ModelFamily.DEVANAGARI),
    BIHARI("bh", "Bihari", PpOcrV5ModelFamily.DEVANAGARI),
    MAITHILI("mai", "Maithili", PpOcrV5ModelFamily.DEVANAGARI),
    ANGIKA("ang", "Angika", PpOcrV5ModelFamily.DEVANAGARI),
    BHOJPURI("bho", "Bhojpuri", PpOcrV5ModelFamily.DEVANAGARI),
    MAGAHI("mah", "Magahi", PpOcrV5ModelFamily.DEVANAGARI),
    SADRI("sck", "Sadri", PpOcrV5ModelFamily.DEVANAGARI),
    NEWAR("new", "Newar", PpOcrV5ModelFamily.DEVANAGARI),
    KONKANI("gom", "Konkani", PpOcrV5ModelFamily.DEVANAGARI),
    SANSKRIT("sa", "Sanskrit", PpOcrV5ModelFamily.DEVANAGARI),
    HARYANVI("bgc", "Haryanvi", PpOcrV5ModelFamily.DEVANAGARI),
    TAMIL("ta", "Tamil", PpOcrV5ModelFamily.TAMIL),
    TELUGU("te", "Telugu", PpOcrV5ModelFamily.TELUGU),
    HUNGARIAN("hu", "Hungarian", PpOcrV5ModelFamily.LATIN),
    SERBIAN_LATIN("rs_latin", "Serbian (Latin)", PpOcrV5ModelFamily.LATIN),
    INDONESIAN("id", "Indonesian", PpOcrV5ModelFamily.LATIN),
    OCCITAN("oc", "Occitan", PpOcrV5ModelFamily.LATIN),
    ICELANDIC("is", "Icelandic", PpOcrV5ModelFamily.LATIN),
    LITHUANIAN("lt", "Lithuanian", PpOcrV5ModelFamily.LATIN),
    MAORI("mi", "Maori", PpOcrV5ModelFamily.LATIN),
    MALAY("ms", "Malay", PpOcrV5ModelFamily.LATIN),
    DUTCH("nl", "Dutch", PpOcrV5ModelFamily.LATIN),
    NORWEGIAN("no", "Norwegian", PpOcrV5ModelFamily.LATIN),
    POLISH("pl", "Polish", PpOcrV5ModelFamily.LATIN),
    SLOVAK("sk", "Slovak", PpOcrV5ModelFamily.LATIN),
    SLOVENIAN("sl", "Slovenian", PpOcrV5ModelFamily.LATIN),
    ALBANIAN("sq", "Albanian", PpOcrV5ModelFamily.LATIN),
    SWEDISH("sv", "Swedish", PpOcrV5ModelFamily.LATIN),
    SWAHILI("sw", "Swahili", PpOcrV5ModelFamily.LATIN),
    TAGALOG("tl", "Tagalog", PpOcrV5ModelFamily.LATIN),
    TURKISH("tr", "Turkish", PpOcrV5ModelFamily.LATIN),
    LATIN("la", "Latin", PpOcrV5ModelFamily.LATIN),
    AZERBAIJANI("az", "Azerbaijani", PpOcrV5ModelFamily.LATIN),
    LATVIAN("lv", "Latvian", PpOcrV5ModelFamily.LATIN),
    PALI("pi", "Pali", PpOcrV5ModelFamily.LATIN),
    VIETNAMESE("vi", "Vietnamese", PpOcrV5ModelFamily.LATIN),
    BASQUE("eu", "Basque", PpOcrV5ModelFamily.LATIN),
    LUXEMBOURGISH("lb", "Luxembourgish", PpOcrV5ModelFamily.LATIN),
    CATALAN("ca", "Catalan", PpOcrV5ModelFamily.LATIN),
    BULGARIAN("bg", "Bulgarian", PpOcrV5ModelFamily.CYRILLIC),
    THAI("th", "Thai", PpOcrV5ModelFamily.THAI);

    val nativeScript: String get() = modelFamily.nativeScript
    val sizeLabel: String get() = modelFamily.sizeLabel
    val description: String get() = "Official PP-OCRv5 model: ${modelFamily.modelName}"

    val recModelFile: String get() = modelFamily.recModelFile
    val dictFile: String get() = modelFamily.dictFile

    companion object {
        val DEFAULT_SELECTION: Set<String> = setOf("en")
        val ALL_CODES: Set<String> = entries.mapTo(linkedSetOf()) { it.code }

        /** Expand legacy script-pack preferences without losing the language coverage they selected. */
        fun normalizeSelection(codes: Collection<String>?): Set<String> {
            if (codes.isNullOrEmpty()) return DEFAULT_SELECTION
            val normalized = linkedSetOf<String>()
            for (raw in codes) {
                val code = raw.trim().lowercase()
                if (entries.any { it.code == code }) {
                    normalized.add(code)
                    continue
                }
                when (code) {
                    "latin", "latin_cjk" -> normalized.addAll(
                        listOf("ch", "chinese_cht", "japan", "en")
                    )
                    "devanagari" -> normalized.addAll(
                        listOf("hi", "mr", "ne", "bh", "mai", "ang", "bho", "mah", "sck", "new", "gom", "sa", "bgc")
                    )
                    "arabic" -> normalized.addAll(listOf("ar", "fa", "ug", "ur", "ps", "sd", "bal"))
                    "tamil" -> normalized.add("ta")
                    "telugu" -> normalized.add("te")
                    "cyrillic" -> normalized.addAll(listOf("ru", "be", "uk", "rs_cyrillic", "bg"))
                    "korean" -> normalized.add("korean")
                }
            }
            return normalized.takeIf { it.isNotEmpty() } ?: DEFAULT_SELECTION
        }

        fun fromCode(code: String?): PpOcrV5ScriptPack =
            entries.firstOrNull { it.code.equals(code, ignoreCase = true) } ?: ENGLISH

        fun resolveSelection(codes: Collection<String>?): List<PpOcrV5ScriptPack> {
            val normalized = normalizeSelection(codes)
            return entries.filter { it.code in normalized }
        }

        fun getDisplayLabel(codes: Collection<String>?): String {
            val resolved = resolveSelection(codes)
            return if (resolved.size == 1) resolved.first().title else "${resolved.size} languages"
        }

        fun languagesForFamily(family: PpOcrV5ModelFamily): List<PpOcrV5ScriptPack> =
            entries.filter { it.modelFamily == family }
    }
}

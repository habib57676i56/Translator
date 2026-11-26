package com.example.translation

import com.google.mlkit.nl.translate.TranslateLanguage

enum class TranslationEngineMode(val labelAr: String, val labelEn: String) {
    OFFLINE_FIRST("أوفلاين أولاً (حزم الجهاز + مفتوح المصدر)", "Offline First (On-Device + Open-Source)"),
    OFFLINE_ONLY("أوفلاين بالكامل (خصوصية 100%)", "Offline Only (100% Local Privacy)"),
    OPENSOURCE_ONLINE("محرك مفتوح المصدر أونلاين (LibreTranslate)", "Online Open-Source (LibreTranslate)")
}

data class SupportedLanguage(
    val code: String,
    val nameAr: String,
    val nameEn: String,
    val nativeName: String,
    val isRtl: Boolean = false,
    val mlKitCode: String? = null
) {
    val supportsOfflinePack: Boolean get() = mlKitCode != null
}

object LanguageCatalog {
    const val AUTO_DETECT = "auto"

    val languages: List<SupportedLanguage> = listOf(
        SupportedLanguage("ar", "العربية", "Arabic", "العربية", isRtl = true, mlKitCode = TranslateLanguage.ARABIC),
        SupportedLanguage("en", "الإنجليزية", "English", "English", mlKitCode = TranslateLanguage.ENGLISH),
        SupportedLanguage("fr", "الفرنسية", "French", "Français", mlKitCode = TranslateLanguage.FRENCH),
        SupportedLanguage("de", "الألمانية", "German", "Deutsch", mlKitCode = TranslateLanguage.GERMAN),
        SupportedLanguage("es", "الإسبانية", "Spanish", "Español", mlKitCode = TranslateLanguage.SPANISH),
        SupportedLanguage("tr", "التركية", "Turkish", "Türkçe", mlKitCode = TranslateLanguage.TURKISH),
        SupportedLanguage("ru", "الروسية", "Russian", "Русский", mlKitCode = TranslateLanguage.RUSSIAN),
        SupportedLanguage("zh", "الصينية", "Chinese", "中文", mlKitCode = TranslateLanguage.CHINESE),
        SupportedLanguage("ja", "اليابانية", "Japanese", "日本語", mlKitCode = TranslateLanguage.JAPANESE),
        SupportedLanguage("ko", "الكورية", "Korean", "한국어", mlKitCode = TranslateLanguage.KOREAN),
        SupportedLanguage("it", "الإيطالية", "Italian", "Italiano", mlKitCode = TranslateLanguage.ITALIAN),
        SupportedLanguage("pt", "البرتغالية", "Portuguese", "Português", mlKitCode = TranslateLanguage.PORTUGUESE),
        SupportedLanguage("uz", "الأوزبكية", "Uzbek", "Oʻzbekcha", mlKitCode = null),
        SupportedLanguage("hi", "الهندية", "Hindi", "हिन्दी", mlKitCode = TranslateLanguage.HINDI),
        SupportedLanguage("ur", "الأردية", "Urdu", "اردو", isRtl = true, mlKitCode = TranslateLanguage.URDU),
        SupportedLanguage("fa", "الفارسية", "Persian", "فارسی", isRtl = true, mlKitCode = TranslateLanguage.PERSIAN),
        SupportedLanguage("nl", "الهولندية", "Dutch", "Nederlands", mlKitCode = TranslateLanguage.DUTCH),
        SupportedLanguage("pl", "البولندية", "Polish", "Polski", mlKitCode = TranslateLanguage.POLISH),
        SupportedLanguage("id", "الإندونيسية", "Indonesian", "Bahasa Indonesia", mlKitCode = TranslateLanguage.INDONESIAN)
    )

    fun findByCode(code: String): SupportedLanguage? =
        languages.firstOrNull { it.code.equals(code, ignoreCase = true) }

    fun displayNameAr(code: String): String {
        if (code == AUTO_DETECT) return "كشف تلقائي"
        return findByCode(code)?.nameAr ?: code.uppercase()
    }
}

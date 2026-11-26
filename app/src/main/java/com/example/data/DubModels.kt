package com.example.data

import java.util.Locale

enum class SadaTab {
    STUDIO,
    DOWNLOADER,
    LIBRARY,
    SETTINGS
}

enum class DubLanguage(
    val code: String,
    val labelAr: String,
    val shortBadge: String,
    val ttsLocaleTag: String,
    val aiDialectPrompt: String
) {
    ARABIC_MSA(
        code = "ar",
        labelAr = "العربية الفصحى",
        shortBadge = "فصحى",
        ttsLocaleTag = "ar-SA",
        aiDialectPrompt = "Modern Standard Arabic (العربية الفصحى السلسة والطبيعية للدبلجة الاحترافية)"
    ),
    ARABIC_SYRIAN(
        code = "ar",
        labelAr = "اللهجة السورية",
        shortBadge = "سوري",
        ttsLocaleTag = "ar-SY",
        aiDialectPrompt = "Natural Syrian Levantine Arabic (اللهجة السورية الشامية الدرامية الطبيعية المستخدمة في الدبلجة الاحترافية، مع عبارات طبيعية مثل: شو، هلق، ليك، منيح، بدي، يلا)"
    ),
    ARABIC_EGYPTIAN(
        code = "ar",
        labelAr = "اللهجة المصرية",
        shortBadge = "مصري",
        ttsLocaleTag = "ar-EG",
        aiDialectPrompt = "Natural Egyptian Colloquial Arabic (اللهجة المصرية الطبيعية السلسة للدبلجة مثل: إيه، دلوقتي، عايز، كده، يلا)"
    ),
    ARABIC_GULF(
        code = "ar",
        labelAr = "اللهجة الخليجية",
        shortBadge = "خليجي",
        ttsLocaleTag = "ar-SA",
        aiDialectPrompt = "Natural Gulf Arabic (اللهجة الخليجية البيضاء الواضحة والطبيعية للدبلجة)"
    ),
    ENGLISH(
        code = "en",
        labelAr = "الإنجليزية",
        shortBadge = "EN",
        ttsLocaleTag = "en-US",
        aiDialectPrompt = "Natural fluent English suitable for voice dubbing"
    ),
    FRENCH(
        code = "fr",
        labelAr = "الفرنسية",
        shortBadge = "FR",
        ttsLocaleTag = "fr-FR",
        aiDialectPrompt = "Natural fluent French suitable for voice dubbing"
    ),
    TURKISH(
        code = "tr",
        labelAr = "التركية",
        shortBadge = "TR",
        ttsLocaleTag = "tr-TR",
        aiDialectPrompt = "Natural fluent Turkish suitable for voice dubbing"
    ),
    GERMAN(
        code = "de",
        labelAr = "الألمانية",
        shortBadge = "DE",
        ttsLocaleTag = "de-DE",
        aiDialectPrompt = "Natural fluent German suitable for voice dubbing"
    ),
    SPANISH(
        code = "es",
        labelAr = "الإسبانية",
        shortBadge = "ES",
        ttsLocaleTag = "es-ES",
        aiDialectPrompt = "Natural fluent Spanish suitable for voice dubbing"
    );

    fun toLocale(): Locale = Locale.forLanguageTag(ttsLocaleTag)

    val isRtl: Boolean
        get() = code == "ar"
}

enum class VoiceStyle(
    val labelAr: String,
    val basePitch: Float,
    val baseSpeed: Float
) {
    AUTO_MULTI("تلقائي متعدد الأصوات", 1.0f, 1.0f),
    CINEMATIC("سينمائي عميق", 0.84f, 0.94f),
    NEWS("إخباري", 1.02f, 1.06f),
    DOCUMENTARY("وثائقي هادئ", 0.92f, 0.92f),
    ENERGETIC("شبابي حماسي", 1.12f, 1.08f)
}

enum class SpeakerGender(val labelAr: String) {
    MALE("متحدث"),
    FEMALE("متحدثة"),
    NARRATOR("الراوي");

    companion object {
        fun fromString(raw: String): SpeakerGender = when (raw.lowercase(Locale.US).trim()) {
            "female", "woman", "girl", "أنثى", "متحدثة" -> FEMALE
            "narrator", "راوي", "الراوي" -> NARRATOR
            else -> MALE
        }
    }
}

enum class DubEnginePreference(val labelAr: String, val descAr: String) {
    SMART_AUTO(
        "تلقائي ذكي (AI + بديل مجاني)",
        "يستخدم تحليل الصوت بالذكاء الاصطناعي تلقائياً عند توفره، وينتقل فوراً للمحرك المجاني المفتوح دون أي توقف"
    ),
    FREE_NO_GOOGLE(
        "الوضع المجاني بدون خدمات جوجل",
        "مثالي للعمل في سوريا ونسخة GitHub APK باستخدام الترجمة المجانية المفتوحة والدبلجة المحلية بالكامل"
    )
}

data class DubSegment(
    val id: Int,
    val startMs: Long,
    val endMs: Long,
    val originalText: String,
    val translatedText: String,
    val speakerName: String = "الراوي",
    val speakerGender: SpeakerGender = SpeakerGender.NARRATOR
)

package com.example.data

import org.json.JSONArray
import org.json.JSONObject
import java.util.Locale

enum class DubLanguage(
    val code: String,
    val displayNameAr: String,
    val badge: String,
    val localeTag: String,
    val promptInstruction: String
) {
    ARABIC_FUSHA(
        code = "ar-fusha",
        displayNameAr = "العربية الفصحى",
        badge = "فصحى",
        localeTag = "ar-SA",
        promptInstruction = "Modern Standard Arabic (العربية الفصحى السليمة والواضحة والمناسبة للدبلجة الاحترافية)"
    ),
    ARABIC_SYRIAN(
        code = "ar-sy",
        displayNameAr = "اللهجة السورية",
        badge = "سوري",
        localeTag = "ar-SY",
        promptInstruction = "Natural Syrian Levantine Arabic dialect (اللهجة السورية الشامية الطبيعية والودودة والمستخدمة في الدبلجة السورية الشهيرة)"
    ),
    ARABIC_EGYPTIAN(
        code = "ar-eg",
        displayNameAr = "اللهجة المصرية",
        badge = "مصري",
        localeTag = "ar-EG",
        promptInstruction = "Natural Egyptian Arabic dialect (اللهجة المصرية الطبيعية والممتعة للدبلجة)"
    ),
    ARABIC_GULF(
        code = "ar-gulf",
        displayNameAr = "اللهجة الخليجية",
        badge = "خليجي",
        localeTag = "ar-AE",
        promptInstruction = "Natural Gulf Arabic dialect (اللهجة الخليجية الطبيعية والواضحة للدبلجة)"
    ),
    ENGLISH(
        code = "en",
        displayNameAr = "الإنجليزية",
        badge = "EN",
        localeTag = "en-US",
        promptInstruction = "Natural conversational American English suitable for voice dubbing"
    ),
    TURKISH(
        code = "tr",
        displayNameAr = "التركية",
        badge = "TR",
        localeTag = "tr-TR",
        promptInstruction = "Natural conversational Turkish suitable for voice dubbing"
    ),
    FRENCH(
        code = "fr",
        displayNameAr = "الفرنسية",
        badge = "FR",
        localeTag = "fr-FR",
        promptInstruction = "Natural conversational French suitable for voice dubbing"
    ),
    GERMAN(
        code = "de",
        displayNameAr = "الألمانية",
        badge = "DE",
        localeTag = "de-DE",
        promptInstruction = "Natural conversational German suitable for voice dubbing"
    ),
    SPANISH(
        code = "es",
        displayNameAr = "الإسبانية",
        badge = "ES",
        localeTag = "es-ES",
        promptInstruction = "Natural conversational Spanish suitable for voice dubbing"
    ),
    RUSSIAN(
        code = "ru",
        displayNameAr = "الروسية",
        badge = "RU",
        localeTag = "ru-RU",
        promptInstruction = "Natural conversational Russian suitable for voice dubbing"
    ),
    JAPANESE(
        code = "ja",
        displayNameAr = "اليابانية",
        badge = "JP",
        localeTag = "ja-JP",
        promptInstruction = "Natural conversational Japanese suitable for voice dubbing"
    ),
    KOREAN(
        code = "ko",
        displayNameAr = "الكورية",
        badge = "KR",
        localeTag = "ko-KR",
        promptInstruction = "Natural conversational Korean suitable for voice dubbing"
    );

    fun toLocale(): Locale = Locale.forLanguageTag(localeTag)

    companion object {
        fun fromCode(code: String): DubLanguage =
            entries.firstOrNull { it.code == code } ?: ARABIC_FUSHA
    }
}

enum class VoiceStyle(
    val displayNameAr: String,
    val basePitch: Float,
    val baseSpeed: Float,
    val autoGenderPitch: Boolean
) {
    AUTO_MULTI_SPEAKER(
        displayNameAr = "تلقائي متعدد الأصوات",
        basePitch = 1.0f,
        baseSpeed = 1.02f,
        autoGenderPitch = true
    ),
    CINEMATIC_DEEP(
        displayNameAr = "سينمائي عميق",
        basePitch = 0.84f,
        baseSpeed = 0.96f,
        autoGenderPitch = false
    ),
    NEWS_ANCHOR(
        displayNameAr = "إخباري رسمي واضح",
        basePitch = 0.98f,
        baseSpeed = 1.04f,
        autoGenderPitch = false
    ),
    ENERGETIC(
        displayNameAr = "حماسي شبابي",
        basePitch = 1.08f,
        baseSpeed = 1.12f,
        autoGenderPitch = true
    ),
    FEMALE_STUDIO(
        displayNameAr = "صوت أنثوي ناعم",
        basePitch = 1.22f,
        baseSpeed = 1.0f,
        autoGenderPitch = false
    )
}

data class DubSegment(
    val id: Int,
    val startMs: Long,
    val endMs: Long,
    val speaker: String,
    val speakerGender: String, // "male" or "female"
    val emotion: String,
    val originalText: String,
    val translatedText: String
) {
    val durationMs: Long
        get() = (endMs - startMs).coerceAtLeast(500L)
}

data class TranslationResult(
    val detectedLanguage: String,
    val summary: String,
    val segments: List<DubSegment>
)

object DubSegmentSerializer {
    fun toJson(segments: List<DubSegment>): String {
        val arr = JSONArray()
        segments.forEach { seg ->
            val obj = JSONObject().apply {
                put("id", seg.id)
                put("startMs", seg.startMs)
                put("endMs", seg.endMs)
                put("speaker", seg.speaker)
                put("speakerGender", seg.speakerGender)
                put("emotion", seg.emotion)
                put("originalText", seg.originalText)
                put("translatedText", seg.translatedText)
            }
            arr.put(obj)
        }
        return arr.toString()
    }

    fun fromJson(json: String): List<DubSegment> {
        if (json.isBlank()) return emptyList()
        return try {
            val arr = JSONArray(json)
            List(arr.length()) { index ->
                val obj = arr.getJSONObject(index)
                DubSegment(
                    id = obj.optInt("id", index + 1),
                    startMs = obj.optLong("startMs", 0L),
                    endMs = obj.optLong("endMs", 2000L),
                    speaker = obj.optString("speaker", "المتحدث 1"),
                    speakerGender = obj.optString("speakerGender", "male"),
                    emotion = obj.optString("emotion", "neutral"),
                    originalText = obj.optString("originalText", ""),
                    translatedText = obj.optString("translatedText", "")
                )
            }
        } catch (_: Exception) {
            emptyList()
        }
    }
}

fun formatTimeMs(ms: Long): String {
    val totalSeconds = (ms / 1000L).coerceAtLeast(0L)
    val minutes = totalSeconds / 60L
    val seconds = totalSeconds % 60L
    return String.format(Locale.US, "%02d:%02d", minutes, seconds)
}

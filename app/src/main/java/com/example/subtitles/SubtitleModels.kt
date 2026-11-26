package com.example.subtitles

enum class SubtitleFormat(val ext: String, val displayName: String, val mimeType: String) {
    SRT("srt", "SRT (SubRip)", "application/x-subrip"),
    VTT("vtt", "VTT (WebVTT)", "text/vtt"),
    ASS("ass", "ASS (Advanced SubStation)", "text/plain"),
    SSA("ssa", "SSA (SubStation Alpha)", "text/plain"),
    TXT("txt", "TXT (Plain / Timestamped)", "text/plain");

    companion object {
        fun fromFileName(name: String): SubtitleFormat? {
            val ext = name.substringAfterLast('.', "").lowercase()
            return entries.firstOrNull { it.ext == ext }
        }
    }
}

enum class SubtitleDisplayMode(val labelAr: String, val labelEn: String) {
    DUAL("الأصلي + المترجم معاً", "Dual (Original + Translated)"),
    TRANSLATED_ONLY("المترجم فقط", "Translated Only"),
    ORIGINAL_ONLY("الأصلي فقط", "Original Only")
}

data class AssEventMeta(
    val layerOrMarked: String = "0",
    val style: String = "Default",
    val actorName: String = "",
    val marginL: String = "0",
    val marginR: String = "0",
    val marginV: String = "0",
    val effect: String = ""
)

data class SubtitleCue(
    val index: Int,
    val startMs: Long,
    val endMs: Long,
    val originalRawText: String,
    val translatedText: String = "",
    val speakerLabel: String? = null,
    val soundDescriptions: List<String> = emptyList(),
    val leadingAssTags: String = "",
    val assMeta: AssEventMeta? = null,
    val vttSettings: String = "",
    val isManuallyEdited: Boolean = false,
    val isTranslating: Boolean = false
) {
    val cleanOriginalForDisplay: String
        get() = originalRawText
            .replace(Regex("\\{\\\\[^}]*\\}"), "")
            .replace("\\N", "\n")
            .replace("\\n", "\n")
            .replace(Regex("</?(?:i|b|u|font[^>]*)>", RegexOption.IGNORE_CASE), "")
            .trim()

    val cleanTranslatedForDisplay: String
        get() = translatedText
            .replace(Regex("\\{\\\\[^}]*\\}"), "")
            .replace("\\N", "\n")
            .replace("\\n", "\n")
            .replace(Regex("</?(?:i|b|u|font[^>]*)>", RegexOption.IGNORE_CASE), "")
            .trim()

    val hasTranslation: Boolean
        get() = translatedText.isNotBlank()
}

data class SubtitleDocument(
    val fileName: String,
    val format: SubtitleFormat,
    val originalHeader: String = "",
    val cues: List<SubtitleCue>
)

data class SubtitleStyleConfig(
    val fontSizeSp: Float = 18f,
    val textColorArgb: Long = 0xFFFFFFFFL,
    val backgroundOpacity: Float = 0.78f,
    val displayMode: SubtitleDisplayMode = SubtitleDisplayMode.DUAL,
    val syncOffsetMs: Long = 0L
)

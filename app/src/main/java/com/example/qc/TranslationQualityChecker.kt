package com.example.qc

import com.example.dictionary.DictionaryEntryEntity
import com.example.subtitles.SubtitleCue

enum class QcIssueType(val labelAr: String, val labelEn: String) {
    EMPTY_ENTRY("مقطع فارغ", "Empty subtitle entry"),
    UNTRANSLATED("سطر غير مترجم", "Untranslated line"),
    SUSPICIOUSLY_SHORT("ترجمة قصيرة جداً (احتمال كلمات مفقودة)", "Suspiciously short / missing words"),
    PUNCTUATION_MISMATCH("علامة ترقيم مفقودة", "Punctuation mismatch"),
    ARABIC_RTL_ISSUE("مشكلة تنسيق عربي/RTL", "Arabic RTL/character issue"),
    TERMINOLOGY_INCONSISTENCY("عدم اتساق في المصطلحات", "Inconsistent terminology")
}

data class QcIssue(
    val cueIndex: Int,
    val type: QcIssueType,
    val detail: String
)

data class QualityReport(
    val totalCues: Int,
    val translatedCues: Int,
    val issues: List<QcIssue>,
    val consistencyNotes: List<String>
) {
    val hasIssues: Boolean get() = issues.isNotEmpty()
    val completionPercent: Int
        get() = if (totalCues == 0) 0 else ((translatedCues * 100) / totalCues).coerceIn(0, 100)
}

object TranslationQualityChecker {

    private val ARABIC_PRESENTATION_FORMS = Regex("[\uFB50-\uFDFF\uFE70-\uFEFF]")
    private val ARABIC_LETTERS = Regex("[\u0600-\u06FF]")
    private val LATIN_LETTERS = Regex("[A-Za-z]")

    fun analyze(
        cues: List<SubtitleCue>,
        sourceLang: String,
        targetLang: String,
        activeDictionary: List<DictionaryEntryEntity> = emptyList()
    ): QualityReport {
        val issues = mutableListOf<QcIssue>()
        var translatedCount = 0
        val sameLanguage = sourceLang.equals(targetLang, ignoreCase = true)

        // Track repeated identical source phrases to detect inconsistent translations
        val sourceToTranslations = mutableMapOf<String, MutableSet<String>>()

        for (cue in cues) {
            val orig = cue.cleanOriginalForDisplay
            val trans = cue.cleanTranslatedForDisplay

            if (orig.isBlank()) {
                issues.add(QcIssue(cue.index, QcIssueType.EMPTY_ENTRY, "النص الأصلي فارغ في المقطع #${cue.index}."))
                continue
            }

            if (trans.isBlank()) {
                issues.add(QcIssue(cue.index, QcIssueType.EMPTY_ENTRY, "المقطع #${cue.index} لم تتم ترجمته بعد."))
                continue
            }

            translatedCount++

            // 1. Untranslated line detection
            if (!sameLanguage && orig.length >= 4 && orig.equals(trans, ignoreCase = true) && hasLetters(orig)) {
                issues.add(
                    QcIssue(
                        cue.index,
                        QcIssueType.UNTRANSLATED,
                        "السطر #${cue.index} مطابق تماماً للأصل وقد يكون غير مترجم."
                    )
                )
            }

            // 2. Suspiciously short / potentially missing words detection
            val origWords = orig.split(Regex("\\s+")).filter { it.any { c -> c.isLetterOrDigit() } }
            val transWords = trans.split(Regex("\\s+")).filter { it.any { c -> c.isLetterOrDigit() } }
            val isCjkTarget = targetLang in listOf("zh", "ja", "ko")
            if (origWords.size >= 6 && !isCjkTarget) {
                val wordRatio = transWords.size.toFloat() / origWords.size.toFloat()
                val charRatio = trans.length.toFloat() / orig.length.toFloat()
                if (wordRatio < 0.35f && charRatio < 0.35f) {
                    issues.add(
                        QcIssue(
                            cue.index,
                            QcIssueType.SUSPICIOUSLY_SHORT,
                            "الترجمة في #${cue.index} قصيرة جداً مقارنة بالأصل (${transWords.size} مقابل ${origWords.size} كلمة) — تحقق من عدم نقص كلمات."
                        )
                    )
                }
            }

            // 3. Punctuation preservation check (? / ؟ and !)
            val origIsQuestion = orig.endsWith("?") || orig.endsWith("؟")
            val transIsQuestion = trans.contains("?") || trans.contains("؟")
            if (origIsQuestion && !transIsQuestion) {
                issues.add(
                    QcIssue(
                        cue.index,
                        QcIssueType.PUNCTUATION_MISMATCH,
                        "المقطع #${cue.index} ينتهي بعلامة استفهام في الأصل وغير موجودة في الترجمة."
                    )
                )
            }

            // 4. Arabic RTL & character integrity check
            if (targetLang == "ar") {
                if (ARABIC_PRESENTATION_FORMS.containsMatchIn(trans)) {
                    issues.add(
                        QcIssue(
                            cue.index,
                            QcIssueType.ARABIC_RTL_ISSUE,
                            "المقطع #${cue.index} يحتوي محارف عرض عربية غير قياسية."
                        )
                    )
                }
                if (!sameLanguage && orig.length >= 6 && LATIN_LETTERS.containsMatchIn(orig) && !ARABIC_LETTERS.containsMatchIn(trans)) {
                    issues.add(
                        QcIssue(
                            cue.index,
                            QcIssueType.UNTRANSLATED,
                            "المقطع #${cue.index} لا يحتوي حروفاً عربية رغم اختيار العربية كلغة هدف."
                        )
                    )
                }
            }

            // 5. Dictionary term compliance check (word-boundary aware)
            for (entry in activeDictionary) {
                if (!entry.enabled || entry.sourceTerm.length < 2) continue
                val term = entry.sourceTerm.trim()
                val escaped = Regex.escape(term)
                val isWordLike = term.first().isLetterOrDigit() && term.last().isLetterOrDigit()
                val pattern = if (isWordLike) "(?<!\\p{L}|\\p{N})$escaped(?!\\p{L}|\\p{N})" else escaped
                val options = if (entry.caseSensitive) emptySet() else setOf(RegexOption.IGNORE_CASE)
                val matchedOrig = Regex(pattern, options).containsMatchIn(orig)
                if (matchedOrig && !trans.contains(entry.targetTerm.trim(), ignoreCase = true)) {
                    issues.add(
                        QcIssue(
                            cue.index,
                            QcIssueType.TERMINOLOGY_INCONSISTENCY,
                            "المصطلح «${entry.sourceTerm}» في #${cue.index} لم يُستخدم بمقابله المعتمد «${entry.targetTerm}»."
                        )
                    )
                }
            }

            // Record repeated phrases
            val normOrig = orig.lowercase().trim()
            if (normOrig.length >= 4) {
                sourceToTranslations.getOrPut(normOrig) { mutableSetOf() }.add(trans.trim())
            }
        }

        // 6. Cross-line repeated sentence consistency check
        val consistencyNotes = mutableListOf<String>()
        for ((src, variants) in sourceToTranslations) {
            if (variants.size > 1) {
                consistencyNotes.add("العبارة «$src» تُرجمت بـ ${variants.size} صيغ مختلفة: ${variants.joinToString(" / ")}")
                val affectedCue = cues.firstOrNull { it.cleanOriginalForDisplay.lowercase().trim() == src }
                if (affectedCue != null) {
                    issues.add(
                        QcIssue(
                            affectedCue.index,
                            QcIssueType.TERMINOLOGY_INCONSISTENCY,
                            "تفاوت ترجمة العبارة المتكررة «$src» عبر عدة مقاطع."
                        )
                    )
                }
            }
        }

        return QualityReport(
            totalCues = cues.size,
            translatedCues = translatedCount,
            issues = issues,
            consistencyNotes = consistencyNotes
        )
    }

    /**
     * Normalizes Arabic punctuation and applies RTL directional mark on mixed-script Arabic lines
     * while preserving Arabic diacritics (تشكيل) and standard UTF-8 characters.
     */
    fun normalizeArabicOutput(text: String, preserveOriginalQuestion: Boolean): String {
        var out = text
            .replace("?", "؟")
            .replace(",", "،")
            .replace(";", "؛")
            .trim()
        if (preserveOriginalQuestion && !out.contains("؟")) {
            out = "$out؟"
        }
        // Add Right-to-Left Mark (\u200F) when line mixes Arabic and Latin/numbers for proper BiDi rendering
        val hasArabic = ARABIC_LETTERS.containsMatchIn(out)
        val hasLatin = LATIN_LETTERS.containsMatchIn(out)
        if (hasArabic && hasLatin && !out.startsWith("\u200F")) {
            out = "\u200F$out"
        }
        return out
    }

    private fun hasLetters(text: String): Boolean = text.any { it.isLetter() }
}

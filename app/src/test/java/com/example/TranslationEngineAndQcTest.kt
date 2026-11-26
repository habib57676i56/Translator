package com.example

import com.example.dictionary.DictionaryEntryEntity
import com.example.dictionary.DictionaryTermEngine
import com.example.qc.QcIssueType
import com.example.qc.TranslationQualityChecker
import com.example.subtitles.SubtitleCue
import com.example.subtitles.SubtitleParser
import com.example.translation.ContextAwareTranslationEngine
import com.example.translation.LanguageCatalog
import com.example.translation.LanguageManager
import com.example.translation.RawTextTranslator
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class TranslationEngineAndQcTest {

    @Test
    fun contextAwareEngine_mergesMultiCueContinuationSentenceAndPreservesSpeaker() = runTest {
        val rawSrt = """
            1
            00:00:01,000 --> 00:00:03,000
            DOCTOR: Although the patient arrived late

            2
            00:00:03,300 --> 00:00:05,800
            with acute myocardial infarction

            3
            00:00:06,100 --> 00:00:09,000
            the emergency team stabilized him quickly.
        """.trimIndent()

        val doc = SubtitleParser.parse(rawSrt, "medical_case.srt")
        val receivedInputs = mutableListOf<String>()

        val dict = listOf(
            DictionaryEntryEntity(
                sourceTerm = "DOCTOR",
                targetTerm = "الطبيب",
                collectionName = "طبي"
            ),
            DictionaryEntryEntity(
                sourceTerm = "myocardial infarction",
                targetTerm = "احتشاء عضلة القلب",
                collectionName = "طبي"
            )
        )

        val stubTranslator = RawTextTranslator { text, _, _ ->
            receivedInputs.add(text)
            // Verify neural translator received the FULL merged sentence with protected token
            if (text.contains("XQTERM0XQ")) {
                "على الرغم من أن المريض وصل متأخراً مصاباً بـ XQTERM0XQ الحاد فقد قام فريق الطوارئ بتثبيت حالته بسرعة."
            } else {
                "ترجمة احتياطية"
            }
        }

        val engine = ContextAwareTranslationEngine(stubTranslator)
        val groups = engine.groupContinuationCues(doc.cues)
        assertEquals(1, groups.size)
        assertEquals(listOf(0, 1, 2), groups[0])

        val translatedCues = engine.translateCues(
            cues = doc.cues,
            sourceLang = "en",
            targetLang = "ar",
            dictionaryEntries = dict
        ) { _, _, _ -> }

        // Only 1 neural translation call happened for the entire 3-cue grammatical sentence
        assertEquals(1, receivedInputs.size)
        assertTrue(receivedInputs[0].contains("Although the patient arrived late"))
        assertTrue(receivedInputs[0].contains("XQTERM0XQ"))
        assertTrue(receivedInputs[0].contains("the emergency team stabilized him quickly."))

        // All 3 cues populated cleanly, speaker preserved on cue 1, medical term restored intact
        assertEquals(3, translatedCues.size)
        assertTrue(translatedCues[0].translatedText.startsWith("الطبيب: "))
        translatedCues.forEach { cue ->
            assertTrue("Cue ${cue.index} should not be empty", cue.translatedText.isNotBlank())
        }
        val combinedTranslated = translatedCues.joinToString(" ") { it.translatedText }
        assertTrue(combinedTranslated.contains("احتشاء عضلة القلب"))
    }

    @Test
    fun dictionaryTermEngine_protectsSlangIdiomsTechnicalMedicalLegalGamingAndUserCorrections() = runTest {
        val entries = listOf(
            DictionaryEntryEntity(sourceTerm = "break a leg", targetTerm = "حظاً موفقاً", collectionName = "تعابير وعامية"),
            DictionaryEntryEntity(sourceTerm = "quantum entanglement", targetTerm = "التشابك الكمّي", collectionName = "تقني وعلمي"),
            DictionaryEntryEntity(sourceTerm = "beyond a reasonable doubt", targetTerm = "بما لا يدع مجالاً للشك المعقول", collectionName = "قانوني وسياسي"),
            DictionaryEntryEntity(sourceTerm = "AFK", targetTerm = "غائب عن الجهاز", collectionName = "ألعاب وإنترنت"),
            DictionaryEntryEntity(sourceTerm = "piece of cake", targetTerm = "في غاية السهولة", collectionName = "تعابير وعامية"),
            // User correction overriding an entire sentence
            DictionaryEntryEntity(
                sourceTerm = "That mission was a piece of cake!",
                targetTerm = "كانت تلك المهمة سهلة للغاية!",
                isUserCorrection = true,
                collectionName = "تصحيحات المستخدم"
            )
        )

        // 1. Exact user correction reuse overrides default neural output completely
        val exact = DictionaryTermEngine.protectTerms("That mission was a piece of cake!", entries)
        assertEquals("كانت تلك المهمة سهلة للغاية!", exact.exactFullMatchTranslation)

        // 2. Multi-domain masking + resilient restoration even when translator lowercases/spaces placeholder
        val sentence = "Hey team, break a leg on the quantum entanglement trial; prove it beyond a reasonable doubt and don't go AFK!"
        val protected = DictionaryTermEngine.protectTerms(sentence, entries)
        assertEquals(4, protected.replacements.size)
        assertFalse(protected.maskedText.contains("break a leg", ignoreCase = true))
        assertFalse(protected.maskedText.contains("quantum entanglement", ignoreCase = true))
        assertFalse(protected.maskedText.contains("beyond a reasonable doubt", ignoreCase = true))
        assertFalse(protected.maskedText.contains("AFK"))

        // Simulate noisy neural translator adding spaces & lowercase around placeholders
        val noisyNeuralOutput = protected.maskedText
            .replace("XQTERM0XQ", "xq term 0 xq")
            .replace("XQTERM1XQ", "XQTERM 1 XQ")
            .replace("XQTERM2XQ", "xqterm2xq")
            .replace("XQTERM3XQ", "XQ TERM 3 XQ")

        val restored = DictionaryTermEngine.restoreTerms(noisyNeuralOutput, protected.replacements)
        assertTrue(restored.contains("حظاً موفقاً"))
        assertTrue(restored.contains("التشابك الكمّي"))
        assertTrue(restored.contains("بما لا يدع مجالاً للشك المعقول"))
        assertTrue(restored.contains("غائب عن الجهاز"))
        assertFalse(restored.contains("XQTERM", ignoreCase = true))
    }

    @Test
    fun contextAwareEngine_preservesHtmlAssTagsSoundDescriptionsAndMultiSpeakerDialogs() = runTest {
        val cues = listOf(
            SubtitleCue(index = 1, startMs = 0, endMs = 2000, originalRawText = "[dramatic music]"),
            SubtitleCue(index = 2, startMs = 2500, endMs = 5000, originalRawText = "<i>Are you using TCP/IP, Dr. Tariq?</i>"),
            SubtitleCue(index = 3, startMs = 5500, endMs = 8000, originalRawText = "- Are you ready?\n- Always."),
            SubtitleCue(index = 4, startMs = 8500, endMs = 11000, originalRawText = "{\\an8}Chapter One", leadingAssTags = "{\\an8}")
        )

        val stub = RawTextTranslator { text, _, _ ->
            when {
                text.contains("dramatic music") -> "موسيقى درامية"
                text.contains("TCP/IP") -> "هل تستخدم TCP/IP, يا دكتور طارق?"
                text.contains("Are you ready") -> "هل أنت مستعد?"
                text.contains("Always") -> "دائماً."
                text.contains("Chapter One") -> "الفصل الأول"
                else -> text
            }
        }

        val engine = ContextAwareTranslationEngine(stub)
        val out = engine.translateCues(cues, "en", "ar", emptyList()) { _, _, _ -> }

        assertEquals("[موسيقى درامية]", out[0].translatedText)
        assertTrue(out[1].translatedText.startsWith("<i>"))
        assertTrue(out[1].translatedText.endsWith("</i>"))
        assertTrue("Arabic question mark should be normalized", out[1].translatedText.contains("؟"))
        assertTrue("Arabic comma should be normalized", out[1].translatedText.contains("،"))
        assertTrue("Mixed Arabic/Latin line should include RTL BiDi mark", out[1].translatedText.contains("\u200F"))
        assertEquals("- هل أنت مستعد؟\n- دائماً.", out[2].translatedText)
        assertEquals("{\\an8}الفصل الأول", out[3].translatedText)
    }

    @Test
    fun qualityChecker_detectsAllDefectTypesWithoutFalsePositives() {
        val dict = listOf(
            DictionaryEntryEntity(sourceTerm = "GG", targetTerm = "لعبة رائعة", collectionName = "ألعاب وإنترنت"),
            DictionaryEntryEntity(sourceTerm = "neural network", targetTerm = "شبكة عصبية", collectionName = "تقني وعلمي")
        )

        val cues = listOf(
            // 1. Empty translated cue
            SubtitleCue(index = 1, startMs = 0, endMs = 1000, originalRawText = "Hello world", translatedText = ""),
            // 2. Untranslated line (identical to English source when target is Arabic)
            SubtitleCue(index = 2, startMs = 1000, endMs = 2000, originalRawText = "Emergency protocol activated", translatedText = "Emergency protocol activated"),
            // 3. Suspiciously short / missing words
            SubtitleCue(
                index = 3,
                startMs = 2000,
                endMs = 5000,
                originalRawText = "We need to evacuate every single resident from the northern coastal district before midnight.",
                translatedText = "يجب الإخلاء."
            ),
            // 4. Punctuation mismatch (question mark dropped)
            SubtitleCue(index = 4, startMs = 5000, endMs = 7000, originalRawText = "Where did you hide the evidence?", translatedText = "أين أخفيت الدليل"),
            // 5. Arabic presentation form RTL warning
            SubtitleCue(index = 5, startMs = 7000, endMs = 9000, originalRawText = "Welcome home", translatedText = "ﻣﺮﺣﺒﺎً بك"),
            // 6. Dictionary non-compliance on "neural network"
            SubtitleCue(index = 6, startMs = 9000, endMs = 12000, originalRawText = "The neural network converged fast.", translatedText = "تقارب النظام بسرعة."),
            // 7. Word-boundary check: "bigger" contains "gg" substring, should NOT trigger GG warning
            SubtitleCue(index = 7, startMs = 12000, endMs = 14000, originalRawText = "We need a bigger screen.", translatedText = "نحتاج شاشة أكبر."),
            // 8 & 9. Repeated source phrase translated inconsistently
            SubtitleCue(index = 8, startMs = 14000, endMs = 16000, originalRawText = "Hold the line!", translatedText = "اثبتوا في مواقعكم!"),
            SubtitleCue(index = 9, startMs = 16000, endMs = 18000, originalRawText = "Hold the line!", translatedText = "أمسك الخط!")
        )

        val report = TranslationQualityChecker.analyze(cues, "en", "ar", dict)
        assertTrue(report.hasIssues)
        assertEquals(9, report.totalCues)
        assertEquals(8, report.translatedCues)

        val issueTypes = report.issues.map { it.type }.toSet()
        assertTrue(QcIssueType.EMPTY_ENTRY in issueTypes)
        assertTrue(QcIssueType.UNTRANSLATED in issueTypes)
        assertTrue(QcIssueType.SUSPICIOUSLY_SHORT in issueTypes)
        assertTrue(QcIssueType.PUNCTUATION_MISMATCH in issueTypes)
        assertTrue(QcIssueType.ARABIC_RTL_ISSUE in issueTypes)
        assertTrue(QcIssueType.TERMINOLOGY_INCONSISTENCY in issueTypes)

        // Ensure cue 7 ("bigger") had NO false-positive dictionary warning for "GG"
        assertTrue(report.issues.none { it.cueIndex == 7 })
        // Ensure repeated phrase inconsistency was captured in consistencyNotes
        assertEquals(1, report.consistencyNotes.size)
    }

    @Test
    fun languageCatalogAndScriptHeuristic_coversAll15RequiredLanguages() {
        val requiredCodes = listOf("ar", "en", "fr", "de", "es", "tr", "ru", "zh", "ja", "ko", "it", "pt", "uz", "hi", "ur")
        requiredCodes.forEach { code ->
            assertTrue("Missing required language: $code", LanguageCatalog.findByCode(code) != null)
        }

        val manager = LanguageManager()
        assertEquals("ar", manager.detectByScriptHeuristic("مرحباً بكم في مترجم الترجمة الاحترافي"))
        assertEquals("ur", manager.detectByScriptHeuristic("یہ فلم بہت اچھی ہے اور کہانی دلچسپ ہے"))
        assertEquals("ru", manager.detectByScriptHeuristic("Привет, добро пожаловать в субтитры"))
        assertEquals("zh", manager.detectByScriptHeuristic("欢迎使用专业视频字幕翻译工具"))
        assertEquals("ja", manager.detectByScriptHeuristic("こんにちは、字幕翻訳テストです"))
        assertEquals("ko", manager.detectByScriptHeuristic("안녕하세요, 자막 번역 테스트입니다"))
        assertEquals("hi", manager.detectByScriptHeuristic("नमस्ते, वीडियो उपशीर्षक अनुवाद में आपका स्वागत है"))
        assertEquals("tr", manager.detectByScriptHeuristic("Merhaba, çok güzel bir gün geçiriyoruz"))
        assertEquals("en", manager.detectByScriptHeuristic("Hello everyone, let's begin the lecture."))
    }
}

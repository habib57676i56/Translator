package com.example

import com.example.subtitles.SubtitleExportManager
import com.example.subtitles.SubtitleFormat
import com.example.subtitles.SubtitleParser
import com.example.subtitles.SubtitleSyncManager
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class SubtitleParserAndExportTest {

    @Test
    fun parseAndExportSrt_preservesSequenceTimestampsTagsSpeakersAndSounds() {
        val rawSrt = """
            1
            00:00:01,250 --> 00:00:04,500
            [dramatic music]
            DOCTOR: <i>We must act now!</i>

            2
            00:00:05,000 --> 00:00:08,750
            - Are you certain?
            - (sighs) Completely certain.
        """.trimIndent()

        val doc = SubtitleParser.parse(rawSrt, "episode01.srt")
        assertEquals(SubtitleFormat.SRT, doc.format)
        assertEquals(2, doc.cues.size)

        val cue1 = doc.cues[0]
        assertEquals(1, cue1.index)
        assertEquals(1250L, cue1.startMs)
        assertEquals(4500L, cue1.endMs)
        assertTrue(cue1.soundDescriptions.contains("[dramatic music]"))
        assertTrue(cue1.originalRawText.contains("<i>We must act now!</i>"))

        val cue2 = doc.cues[1]
        assertEquals(2, cue2.index)
        assertEquals(5000L, cue2.startMs)
        assertEquals(8750L, cue2.endMs)
        assertTrue(cue2.soundDescriptions.contains("(sighs)"))

        val translatedDoc = doc.copy(
            cues = listOf(
                cue1.copy(translatedText = "[موسيقى درامية]\nالطبيب: <i>يجب أن نتصرف الآن!</i>"),
                cue2.copy(translatedText = "- هل أنت متأكد؟\n- (يتنهد) متأكد تماماً.")
            )
        )

        val exportedSrt = SubtitleExportManager.serialize(translatedDoc, SubtitleFormat.SRT)
        assertTrue(exportedSrt.contains("1\n00:00:01,250 --> 00:00:04,500"))
        assertTrue(exportedSrt.contains("2\n00:00:05,000 --> 00:00:08,750"))
        assertTrue(exportedSrt.contains("<i>يجب أن نتصرف الآن!</i>"))

        // Re-parse exported SRT to verify lossless structural round-trip
        val reparsed = SubtitleParser.parse(exportedSrt, "episode01_ar.srt")
        assertEquals(2, reparsed.cues.size)
        assertEquals(1250L, reparsed.cues[0].startMs)
        assertEquals(8750L, reparsed.cues[1].endMs)
    }

    @Test
    fun parseAndExportVtt_preservesHeaderShortTimestampsAndCueSettings() {
        val rawVtt = """
            WEBVTT

            NOTE Medical Lecture Subtitles

            00:02.500 --> 00:05.800 align:start position:10%
            Welcome to cardiology basics.

            00:01:10.000 --> 00:01:14.250
            Today we review myocardial infarction.
        """.trimIndent()

        val doc = SubtitleParser.parse(rawVtt, "lecture.vtt")
        assertEquals(SubtitleFormat.VTT, doc.format)
        assertTrue(doc.originalHeader.contains("WEBVTT"))
        assertTrue(doc.originalHeader.contains("NOTE Medical Lecture Subtitles"))
        assertEquals(2, doc.cues.size)
        assertEquals(2500L, doc.cues[0].startMs)
        assertEquals("align:start position:10%", doc.cues[0].vttSettings)
        assertEquals(70_000L, doc.cues[1].startMs)

        val exported = SubtitleExportManager.serialize(
            doc.copy(
                cues = doc.cues.mapIndexed { idx, cue ->
                    cue.copy(
                        translatedText = if (idx == 0) "مرحباً بكم في أساسيات طب القلب."
                        else "اليوم نراجع احتشاء عضلة القلب."
                    )
                }
            ),
            SubtitleFormat.VTT,
            bilingual = true
        )
        assertTrue(exported.startsWith("WEBVTT"))
        assertTrue(exported.contains("00:00:02.500 --> 00:00:05.800 align:start position:10%"))
        assertTrue(exported.contains("Welcome to cardiology basics.\nمرحباً بكم في أساسيات طب القلب."))
    }

    @Test
    fun parseAndExportAss_preservesScriptHeaderStylesActorAndOverrideTags() {
        val rawAss = """
            [Script Info]
            Title: Sci-Fi Documentary
            ScriptType: v4.00+

            [V4+ Styles]
            Format: Name, Fontname, Fontsize, PrimaryColour, SecondaryColour, OutlineColour, BackColour, Bold, Italic, Underline, StrikeOut, ScaleX, ScaleY, Spacing, Angle, BorderStyle, Outline, Shadow, Alignment, MarginL, MarginR, MarginV, Encoding
            Style: TopNote,Arial,22,&H00FFFFFF,&H0000FFFF,&H00000000,&H64000000,0,0,0,0,100,100,0,0,1,2,1,8,10,10,10,1

            [Events]
            Format: Layer, Start, End, Style, Name, MarginL, MarginR, MarginV, Effect, Text
            Dialogue: 0,0:00:03.10,0:00:07.45,TopNote,Narrator,0,0,0,,{\an8\b1}Quantum entanglement\Nconnects distant particles.
        """.trimIndent()

        val doc = SubtitleParser.parse(rawAss, "scifi.ass")
        assertEquals(SubtitleFormat.ASS, doc.format)
        assertEquals(1, doc.cues.size)

        val cue = doc.cues[0]
        assertEquals(3100L, cue.startMs)
        assertEquals(7450L, cue.endMs)
        assertEquals("{\\an8\\b1}", cue.leadingAssTags)
        assertEquals("TopNote", cue.assMeta?.style)
        assertEquals("Narrator", cue.assMeta?.actorName)

        val translatedDoc = doc.copy(
            cues = listOf(cue.copy(translatedText = "التشابك الكمّي\nيربط الجسيمات البعيدة."))
        )
        val exportedAss = SubtitleExportManager.serialize(translatedDoc, SubtitleFormat.ASS)
        assertTrue(exportedAss.contains("Title: Sci-Fi Documentary"))
        assertTrue(exportedAss.contains("Style: TopNote,Arial"))
        assertTrue(exportedAss.contains("Dialogue: 0,0:00:03.10,0:00:07.45,TopNote,Narrator,0,0,0,,{\\an8\\b1}التشابك الكمّي\\Nيربط الجسيمات البعيدة."))
    }

    @Test
    fun parseAndExportSsa_preservesV4StylesAndMarkedField() {
        val rawSsa = """
            [Script Info]
            Title: Classic Film
            ScriptType: v4.00

            [V4 Styles]
            Format: Name, Fontname, Fontsize, PrimaryColour, SecondaryColour, TertiaryColour, BackColour, Bold, Italic, BorderStyle, Outline, Shadow, Alignment, MarginL, MarginR, MarginV, AlphaLevel, Encoding
            Style: Default,Arial,20,16777215,65535,65535,0,0,0,1,2,2,2,10,10,10,0,1

            [Events]
            Format: Marked, Start, End, Style, Name, MarginL, MarginR, MarginV, Effect, Text
            Dialogue: Marked=0,0:01:02.50,0:01:06.00,Default,Hero,0,0,0,,Don't give up yet!
        """.trimIndent()

        val doc = SubtitleParser.parse(rawSsa, "classic.ssa")
        assertEquals(SubtitleFormat.SSA, doc.format)
        assertEquals(1, doc.cues.size)
        assertEquals("Marked=0", doc.cues[0].assMeta?.layerOrMarked)
        assertEquals(62_500L, doc.cues[0].startMs)

        val exported = SubtitleExportManager.serialize(
            doc.copy(cues = listOf(doc.cues[0].copy(translatedText = "لا تستسلم بعد!"))),
            SubtitleFormat.SSA
        )
        assertTrue(exported.contains("[V4 Styles]"))
        assertTrue(exported.contains("Dialogue: Marked=0,0:01:02.50,0:01:06.00,Default,Hero,0,0,0,,لا تستسلم بعد!"))
    }

    @Test
    fun parseAndExportTxt_handlesTimestampedAndPlainScripts() {
        val timestampedTxt = """
            [00:05] Welcome everyone to the summit.
            [00:12] Let's discuss renewable energy policies.
            [00:20] Thank you for listening.
        """.trimIndent()

        val doc1 = SubtitleParser.parse(timestampedTxt, "speech.txt")
        assertEquals(SubtitleFormat.TXT, doc1.format)
        assertEquals(3, doc1.cues.size)
        assertEquals(5000L, doc1.cues[0].startMs)
        assertEquals(12_000L, doc1.cues[1].startMs)
        assertEquals(20_000L, doc1.cues[2].startMs)

        val plainTxt = "First subtitle line without timestamps.\nSecond subtitle line without timestamps."
        val doc2 = SubtitleParser.parse(plainTxt, "notes.txt")
        assertEquals(2, doc2.cues.size)
        assertTrue(doc2.cues[1].startMs > doc2.cues[0].endMs)

        val exported = SubtitleExportManager.serialize(doc1, SubtitleFormat.TXT)
        assertTrue(exported.contains("[00:05]"))
        assertTrue(exported.contains("[00:12]"))
    }

    @Test
    fun longSubtitleFile_200Cues_parsedAndExportedWithZeroDrops() {
        val sb = StringBuilder()
        val count = 200
        for (i in 1..count) {
            val startSec = (i - 1) * 3
            val endSec = startSec + 2
            val sH = startSec / 3600
            val sM = (startSec % 3600) / 60
            val sS = startSec % 60
            val eH = endSec / 3600
            val eM = (endSec % 3600) / 60
            val eS = endSec % 60
            sb.append("$i\n")
            sb.append(String.format("%02d:%02d:%02d,000 --> %02d:%02d:%02d,500\n", sH, sM, sS, eH, eM, eS))
            sb.append("Subtitle line number $i with complex clause and clear timing.\n\n")
        }

        val doc = SubtitleParser.parse(sb.toString(), "feature_film.srt")
        assertEquals(count, doc.cues.size)
        assertEquals(1, doc.cues.first().index)
        assertEquals(count, doc.cues.last().index)

        val exported = SubtitleExportManager.serialize(doc, SubtitleFormat.SRT)
        val reparsed = SubtitleParser.parse(exported, "feature_film_out.srt")
        assertEquals(count, reparsed.cues.size)
        assertEquals(doc.cues.last().startMs, reparsed.cues.last().startMs)
    }

    @Test
    fun arabicDiacriticsAndRtl_preservedLosslesslyAcrossParseAndExport() {
        val arabicSrt = """
            1
            00:00:01,000 --> 00:00:04,500
            بِسْمِ اللَّهِ الرَّحْمَٰنِ الرَّحِيمِ — السَّلَامُ عَلَيْكُمْ وَرَحْمَةُ اللَّهِ.

            2
            00:00:05,000 --> 00:00:09,000
            هَلْ تَعْلَمُ أَنَّ الذَّكَاءَ الْبَشَرِيَّ يَصْنَعُ الْمَعْرِفَةَ؟
        """.trimIndent()

        val doc = SubtitleParser.parse(arabicSrt, "arabic_diacritics.srt")
        assertEquals(2, doc.cues.size)
        assertTrue(doc.cues[0].originalRawText.contains("بِسْمِ اللَّهِ"))
        assertTrue(doc.cues[1].originalRawText.contains("؟"))

        val exported = SubtitleExportManager.serialize(doc, SubtitleFormat.SRT)
        assertTrue(exported.contains("بِسْمِ اللَّهِ الرَّحْمَٰنِ الرَّحِيمِ"))
        assertTrue(exported.contains("هَلْ تَعْلَمُ أَنَّ الذَّكَاءَ الْبَشَرِيَّ يَصْنَعُ الْمَعْرِفَةَ؟"))
    }

    @Test
    fun subtitleSyncManager_appliesOffsetNonDestructivelyAndFindsActiveCues() {
        val rawSrt = """
            1
            00:00:10,000 --> 00:00:14,000
            First line

            2
            00:00:15,000 --> 00:00:18,000
            Second line
        """.trimIndent()
        val originalDoc = SubtitleParser.parse(rawSrt, "sync.srt")

        // No offset: active at 12,000ms
        assertEquals(1, SubtitleSyncManager.findActiveCues(originalDoc.cues, 12_000L, 0L).size)

        // +2000ms delay: cue 1 now shows from 12,000ms to 16,000ms, NOT at 11,000ms
        assertTrue(SubtitleSyncManager.findActiveCues(originalDoc.cues, 11_000L, 2000L).isEmpty())
        assertEquals(1, SubtitleSyncManager.findActiveCues(originalDoc.cues, 15_500L, 2000L).first().index)

        // -2000ms advance: cue 1 now shows from 8,000ms to 12,000ms
        assertEquals(1, SubtitleSyncManager.findActiveCues(originalDoc.cues, 9_000L, -2000L).first().index)

        // Permanent shift creates a copy without mutating original document
        val shifted = SubtitleSyncManager.applyPermanentOffset(originalDoc, 1500L)
        assertEquals(10_000L, originalDoc.cues[0].startMs)
        assertEquals(11_500L, shifted.cues[0].startMs)
        assertNotEquals(originalDoc.cues[0].startMs, shifted.cues[0].startMs)
        assertFalse(shifted.cues.isEmpty())
    }
}

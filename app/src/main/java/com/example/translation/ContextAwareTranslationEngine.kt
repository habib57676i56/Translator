package com.example.translation

import com.example.dictionary.DictionaryEntryEntity
import com.example.dictionary.DictionaryTermEngine
import com.example.qc.TranslationQualityChecker
import com.example.subtitles.SubtitleCue
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.ensureActive
import java.util.concurrent.ConcurrentHashMap
import kotlin.coroutines.coroutineContext

fun interface RawTextTranslator {
    suspend fun translate(text: String, sourceLang: String, targetLang: String): String
}

/**
 * Context-aware subtitle translation orchestrator:
 * - Preserves ASS/HTML formatting tags, line breaks, speaker labels, and sound descriptions.
 * - Merges split multi-cue sentences so the neural engine translates full grammatical context
 *   rather than broken word fragments, then re-splits cleanly back onto exact original cue slots.
 * - Enforces user dictionary terms, domain terminology, idioms, acronyms, and previous corrections.
 * - Maintains cross-file translation consistency via session memory cache.
 * - Normalizes Arabic RTL/punctuation while preserving diacritics.
 */
class ContextAwareTranslationEngine(
    private val rawTranslator: RawTextTranslator
) {
    private val sessionCache = ConcurrentHashMap<String, String>()

    private val HTML_TAG_WRAP_REGEX = Regex("""^(<(?:i|b|u|font[^>]*)>)(.+)(</(?:i|b|u|font)>)$""", setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL))
    private val SENTENCE_END_CHARS = setOf('.', '!', '?', '؟', '。', '！', '？', '"', '»', '”', ')', ']')
    private val SOUND_ONLY_REGEX = Regex("""^(\[[^\]\n]+\]|\([^\)\n]+\)|♪[^♪\n]+♪)$""")

    fun clearSessionCache() {
        sessionCache.clear()
    }

    /**
     * Translates an entire list of cues with zero line count limits, grouping continuation cues
     * for natural context-aware sentence translation and reporting live progress.
     */
    suspend fun translateCues(
        cues: List<SubtitleCue>,
        sourceLang: String,
        targetLang: String,
        dictionaryEntries: List<DictionaryEntryEntity>,
        skipAlreadyTranslated: Boolean = false,
        onCueUpdated: (cueIndex: Int, translatedText: String, completedCount: Int) -> Unit
    ): List<SubtitleCue> {
        val mutable = cues.toMutableList()
        val groups = groupContinuationCues(cues)
        var completed = 0

        for (group in groups) {
            coroutineContext.ensureActive()
            val indicesToTranslate = group.filter { idx ->
                val cue = mutable[idx]
                !skipAlreadyTranslated || cue.translatedText.isBlank()
            }
            if (indicesToTranslate.isEmpty()) {
                completed += group.size
                continue
            }

            try {
                if (group.size == 1) {
                    val idx = group.first()
                    val translated = translateSingleCue(mutable[idx], sourceLang, targetLang, dictionaryEntries)
                    mutable[idx] = mutable[idx].copy(translatedText = translated, isTranslating = false)
                    completed++
                    onCueUpdated(idx, translated, completed)
                } else {
                    val groupCues = group.map { mutable[it] }
                    val translatedList = translateContextGroup(groupCues, sourceLang, targetLang, dictionaryEntries)
                    group.forEachIndexed { localPos, globalIdx ->
                        val text = translatedList.getOrElse(localPos) { groupCues[localPos].originalRawText }
                        mutable[globalIdx] = mutable[globalIdx].copy(translatedText = text, isTranslating = false)
                        completed++
                        onCueUpdated(globalIdx, text, completed)
                    }
                }
            } catch (e: CancellationException) {
                throw e
            }
        }

        return mutable
    }

    /**
     * Groups up to 3 consecutive cues that belong to one continuous sentence across timestamps
     * (no terminal sentence punctuation, same speaker, gap <= 1400ms, not sound-only cues).
     */
    fun groupContinuationCues(cues: List<SubtitleCue>): List<List<Int>> {
        val groups = mutableListOf<List<Int>>()
        var i = 0
        while (i < cues.size) {
            val currentGroup = mutableListOf(i)
            while (currentGroup.size < 3 && i + 1 < cues.size) {
                val curr = cues[i]
                val next = cues[i + 1]
                if (!shouldMergeWithNext(curr, next)) break
                i++
                currentGroup.add(i)
            }
            groups.add(currentGroup)
            i++
        }
        return groups
    }

    private fun shouldMergeWithNext(curr: SubtitleCue, next: SubtitleCue): Boolean {
        val gap = next.startMs - curr.endMs
        if (gap < -200L || gap > 1400L) return false
        val currText = curr.cleanOriginalForDisplay.trim()
        val nextText = next.cleanOriginalForDisplay.trim()
        if (currText.isEmpty() || nextText.isEmpty()) return false
        if (SOUND_ONLY_REGEX.matches(currText) || SOUND_ONLY_REGEX.matches(nextText)) return false
        if (next.speakerLabel != null || nextText.startsWith("-") || nextText.startsWith("—")) return false
        if (curr.leadingAssTags != next.leadingAssTags) return false
        val lastChar = currText.last()
        return lastChar !in SENTENCE_END_CHARS
    }

    suspend fun translateSingleCue(
        cue: SubtitleCue,
        sourceLang: String,
        targetLang: String,
        dictionaryEntries: List<DictionaryEntryEntity>
    ): String {
        val raw = cue.originalRawText
        if (raw.isBlank()) return ""

        val leadingTags = cue.leadingAssTags
        val withoutAss = raw.removePrefix(leadingTags)

        // Preserve outer HTML styling tag (e.g. <i>...</i>)
        val htmlMatch = HTML_TAG_WRAP_REGEX.find(withoutAss.trim())
        val prefixHtml = htmlMatch?.groupValues?.getOrNull(1).orEmpty()
        val suffixHtml = htmlMatch?.groupValues?.getOrNull(3).orEmpty()
        val innerBody = htmlMatch?.groupValues?.getOrNull(2) ?: withoutAss

        // Preserve speaker label (e.g. "DOCTOR: ") while translating dialogue cleanly
        val speakerPrefix = cue.speakerLabel?.takeIf { innerBody.trimStart().startsWith(it) }.orEmpty()
        val dialogueBody = if (speakerPrefix.isNotEmpty()) {
            innerBody.trimStart().removePrefix(speakerPrefix).trimStart()
        } else {
            innerBody
        }

        // Preserve multi-line dialog turns (e.g. "- Are you sure?\n- Yes, completely.")
        val usesAssBreak = dialogueBody.contains("\\N")
        val normalizedBody = dialogueBody.replace("\\N", "\n").replace("\\n", "\n")
        val lines = normalizedBody.split("\n")
        val isMultiSpeakerDialog = lines.size > 1 && lines.any { it.trimStart().startsWith("-") || it.trimStart().startsWith("—") }

        val translatedBody = if (isMultiSpeakerDialog) {
            lines.map { line ->
                val dashPrefix = when {
                    line.trimStart().startsWith("- ") -> "- "
                    line.trimStart().startsWith("— ") -> "— "
                    line.trimStart().startsWith("-") -> "- "
                    else -> ""
                }
                val cleanLine = line.trimStart().removePrefix("-").removePrefix("—").trim()
                if (cleanLine.isBlank()) "" else dashPrefix + translateCorePhrase(cleanLine, sourceLang, targetLang, dictionaryEntries)
            }.joinToString(if (usesAssBreak) "\\N" else "\n")
        } else {
            val joined = lines.joinToString(" ") { it.trim() }.replace(Regex("\\s{2,}"), " ").trim()
            val translatedJoined = translateCorePhrase(joined, sourceLang, targetLang, dictionaryEntries)
            if (lines.size > 1 && translatedJoined.length > 38) {
                rebalanceIntoLines(translatedJoined, lines.size, if (usesAssBreak) "\\N" else "\n")
            } else {
                translatedJoined
            }
        }

        val translatedSpeaker = if (speakerPrefix.isNotEmpty()) {
            val cleanName = speakerPrefix.trimEnd().removeSuffix(":").trim()
            val dictSpeaker = DictionaryTermEngine.protectTerms(cleanName, dictionaryEntries).exactFullMatchTranslation
            "${dictSpeaker ?: cleanName}: "
        } else {
            ""
        }

        return "$leadingTags$prefixHtml$translatedSpeaker$translatedBody$suffixHtml"
    }

    private suspend fun translateContextGroup(
        groupCues: List<SubtitleCue>,
        sourceLang: String,
        targetLang: String,
        dictionaryEntries: List<DictionaryEntryEntity>
    ): List<String> {
        val firstSpeaker = groupCues.firstOrNull()?.speakerLabel.orEmpty()
        val cleanParts = groupCues.mapIndexed { idx, cue ->
            val display = cue.cleanOriginalForDisplay.replace("\n", " ").replace(Regex("\\s{2,}"), " ").trim()
            if (idx == 0 && firstSpeaker.isNotEmpty() && display.startsWith(firstSpeaker)) {
                display.removePrefix(firstSpeaker).trimStart()
            } else {
                display
            }
        }
        val mergedSentence = cleanParts.joinToString(" ")
        val translatedMerged = translateCorePhrase(mergedSentence, sourceLang, targetLang, dictionaryEntries)

        // Proportionally re-split translated full sentence across original cues without dropping a word
        val totalSrcLen = cleanParts.sumOf { it.length.coerceAtLeast(1) }.toFloat()
        val weights = cleanParts.map { it.length.coerceAtLeast(1) / totalSrcLen }
        val splitParts = splitProportionallyByWords(translatedMerged, weights)

        val translatedSpeaker = if (firstSpeaker.isNotEmpty()) {
            val cleanName = firstSpeaker.trimEnd().removeSuffix(":").trim()
            val dictSpeaker = DictionaryTermEngine.protectTerms(cleanName, dictionaryEntries).exactFullMatchTranslation
            "${dictSpeaker ?: cleanName}: "
        } else {
            ""
        }

        return groupCues.mapIndexed { idx, cue ->
            val part = splitParts.getOrElse(idx) { "" }.ifBlank {
                // Guarantee we never leave a cue silently empty
                translateCorePhrase(cleanParts[idx], sourceLang, targetLang, dictionaryEntries)
            }
            val leading = cue.leadingAssTags
            val prefix = if (idx == 0) translatedSpeaker else ""
            "$leading$prefix$part"
        }
    }

    private suspend fun translateCorePhrase(
        phrase: String,
        sourceLang: String,
        targetLang: String,
        dictionaryEntries: List<DictionaryEntryEntity>
    ): String {
        val trimmed = phrase.trim()
        if (trimmed.isEmpty()) return ""

        // Preserve bracketed sound descriptions like [dramatic music] or (sighs) while translating inside
        val soundMatch = SOUND_ONLY_REGEX.find(trimmed)
        if (soundMatch != null) {
            val open = trimmed.first()
            val close = trimmed.last()
            val inner = trimmed.substring(1, trimmed.length - 1).trim()
            val translatedInner = translateProtectedCached(inner, sourceLang, targetLang, dictionaryEntries)
            return "$open$translatedInner$close"
        }

        return translateProtectedCached(trimmed, sourceLang, targetLang, dictionaryEntries)
    }

    private suspend fun translateProtectedCached(
        text: String,
        sourceLang: String,
        targetLang: String,
        dictionaryEntries: List<DictionaryEntryEntity>
    ): String {
        val protected = DictionaryTermEngine.protectTerms(text, dictionaryEntries)
        if (protected.exactFullMatchTranslation != null) {
            return postProcessOutput(protected.exactFullMatchTranslation, text, targetLang)
        }

        val cacheKey = "$sourceLang|$targetLang|${protected.maskedText}"
        val rawTranslated = sessionCache[cacheKey] ?: run {
            val result = rawTranslator.translate(protected.maskedText, sourceLang, targetLang)
            if (result.isNotBlank()) {
                sessionCache[cacheKey] = result
            }
            result
        }

        val restored = DictionaryTermEngine.restoreTerms(rawTranslated, protected.replacements)
        return postProcessOutput(restored, text, targetLang)
    }

    private fun postProcessOutput(
        translated: String,
        original: String,
        targetLang: String
    ): String {
        val trimmed = translated.trim()
        if (trimmed.isEmpty()) return original
        val origQuestion = original.trimEnd().endsWith("?") || original.trimEnd().endsWith("؟")
        return if (targetLang.equals("ar", ignoreCase = true)) {
            TranslationQualityChecker.normalizeArabicOutput(trimmed, preserveOriginalQuestion = origQuestion)
        } else {
            if (origQuestion && !trimmed.contains("?")) "$trimmed?" else trimmed
        }
    }

    private fun splitProportionallyByWords(text: String, weights: List<Float>): List<String> {
        val words = text.trim().split(Regex("\\s+")).filter { it.isNotEmpty() }
        if (words.isEmpty()) return List(weights.size) { "" }
        if (words.size <= weights.size) {
            return List(weights.size) { idx -> words.getOrElse(idx) { "" } }
        }

        val result = mutableListOf<String>()
        var cursor = 0
        val totalWords = words.size

        for (i in weights.indices) {
            if (i == weights.lastIndex) {
                result.add(words.subList(cursor, totalWords).joinToString(" "))
            } else {
                val remainingSlots = weights.size - i - 1
                val desiredCount = (totalWords * weights[i]).toInt().coerceAtLeast(1)
                val maxAllowed = (totalWords - cursor - remainingSlots).coerceAtLeast(1)
                val takeCount = desiredCount.coerceAtMost(maxAllowed)
                result.add(words.subList(cursor, cursor + takeCount).joinToString(" "))
                cursor += takeCount
            }
        }
        return result
    }

    private fun rebalanceIntoLines(text: String, targetLines: Int, lineBreak: String): String {
        val words = text.split(Regex("\\s+")).filter { it.isNotEmpty() }
        if (words.size < 4 || targetLines <= 1) return text
        val perLine = (words.size + targetLines - 1) / targetLines
        return words.chunked(perLine).joinToString(lineBreak) { it.joinToString(" ") }
    }
}

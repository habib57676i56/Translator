package com.example.dictionary

data class ProtectedTextResult(
    val maskedText: String,
    val replacements: Map<String, String>,
    val exactFullMatchTranslation: String? = null
)

/**
 * Protects user dictionary terms, idioms, acronyms, and previous corrections during neural
 * translation using collision-proof uppercase alphanumeric placeholders, then restores them
 * cleanly to guarantee domain accuracy and cross-subtitle terminology consistency.
 */
object DictionaryTermEngine {

    fun protectTerms(
        text: String,
        entries: List<DictionaryEntryEntity>
    ): ProtectedTextResult {
        val active = entries.filter { it.enabled && it.sourceTerm.isNotBlank() && it.targetTerm.isNotBlank() }
        if (active.isEmpty() || text.isBlank()) {
            return ProtectedTextResult(text, emptyMap())
        }

        val trimmed = text.trim()
        // 1. Check exact full-line correction match first (e.g., saved user sentence correction)
        val exactMatch = active
            .sortedByDescending { it.isUserCorrection }
            .firstOrNull { entry ->
                if (entry.caseSensitive) entry.sourceTerm.trim() == trimmed
                else entry.sourceTerm.trim().equals(trimmed, ignoreCase = true)
            }
        if (exactMatch != null) {
            return ProtectedTextResult(
                maskedText = text,
                replacements = emptyMap(),
                exactFullMatchTranslation = exactMatch.targetTerm
            )
        }

        // 2. Sort longest phrases first (user corrections prioritized) so multi-word idioms match before single words
        val ordered = active.sortedWith(
            compareByDescending<DictionaryEntryEntity> { it.isUserCorrection }
                .thenByDescending { it.sourceTerm.length }
        )

        var working = text
        val tokenMap = linkedMapOf<String, String>()
        var tokenIndex = 0

        for (entry in ordered) {
            val escaped = Regex.escape(entry.sourceTerm.trim())
            val isWordLike = entry.sourceTerm.first().isLetterOrDigit() && entry.sourceTerm.last().isLetterOrDigit()
            val patternStr = if (isWordLike) "(?<!\\p{L}|\\p{N})$escaped(?!\\p{L}|\\p{N})" else escaped
            val options = if (entry.caseSensitive) emptySet() else setOf(RegexOption.IGNORE_CASE)
            val regex = Regex(patternStr, options)

            if (regex.containsMatchIn(working)) {
                val token = "XQTERM${tokenIndex}XQ"
                working = regex.replace(working, token)
                tokenMap[token] = entry.targetTerm.trim()
                tokenIndex++
            }
        }

        return ProtectedTextResult(maskedText = working, replacements = tokenMap)
    }

    fun restoreTerms(
        translatedText: String,
        replacements: Map<String, String>
    ): String {
        if (replacements.isEmpty()) return translatedText
        var restored = translatedText
        for ((token, targetTerm) in replacements) {
            // Neural engines sometimes lowercase or add spaces inside uppercase placeholders
            val numPart = token.removePrefix("XQTERM").removeSuffix("XQ")
            val flexiblePattern = Regex(
                "XQ\\s*TERM\\s*${Regex.escape(numPart)}\\s*XQ",
                RegexOption.IGNORE_CASE
            )
            restored = flexiblePattern.replace(restored, Regex.escapeReplacement(targetTerm))
        }
        return restored.replace(Regex("\\s{2,}"), " ").trim()
    }
}

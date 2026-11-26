package com.example.subtitles

import java.util.Locale

object SubtitleParser {

    private val SRT_TIME_REGEX = Regex(
        """(\d{1,2}):(\d{2}):(\d{2})[,.](\d{1,3})\s*-->\s*(\d{1,2}):(\d{2}):(\d{2})[,.](\d{1,3})(.*)"""
    )
    private val VTT_SHORT_TIME_REGEX = Regex(
        """(\d{2}):(\d{2})\.(\d{1,3})\s*-->\s*(\d{2}):(\d{2})\.(\d{1,3})(.*)"""
    )
    private val TXT_TIMESTAMP_REGEX = Regex(
        """^\[?(\d{1,2}:)?(\d{1,2}):(\d{2})(?:[.,](\d{1,3}))?\]?\s*(?:[-–—:]\s*)?(.+)$"""
    )
    private val LEADING_ASS_TAG_REGEX = Regex("""^((?:\{\\[^}]*\})+)""")
    private val SPEAKER_REGEX = Regex("""^([A-Z\u0600-\u06FF][A-Za-z0-9\u0600-\u06FF\s._-]{0,24}:\s*|\[[A-Z\u0600-\u06FF][^\]\n]{1,22}\]:\s*)""")
    private val SOUND_DESC_REGEX = Regex("""(\[[^\]\n]{2,45}\]|\([^\)\n]{2,45}\)|♪[^♪\n]{1,60}♪)""")

    fun detectFormat(fileName: String, rawContent: String): SubtitleFormat {
        val cleaned = rawContent.removePrefix("\uFEFF").trimStart()
        return when {
            cleaned.startsWith("WEBVTT", ignoreCase = true) -> SubtitleFormat.VTT
            cleaned.contains("[Script Info]", ignoreCase = true) && cleaned.contains("Dialogue:", ignoreCase = true) -> {
                if (fileName.endsWith(".ssa", ignoreCase = true) || cleaned.contains("[V4 Styles]", ignoreCase = true)) {
                    SubtitleFormat.SSA
                } else {
                    SubtitleFormat.ASS
                }
            }
            SRT_TIME_REGEX.containsMatchIn(cleaned) -> {
                if (fileName.endsWith(".vtt", ignoreCase = true)) SubtitleFormat.VTT else SubtitleFormat.SRT
            }
            VTT_SHORT_TIME_REGEX.containsMatchIn(cleaned) -> SubtitleFormat.VTT
            else -> SubtitleFormat.fromFileName(fileName) ?: SubtitleFormat.TXT
        }
    }

    fun parse(rawContent: String, fileName: String = "subtitles.srt"): SubtitleDocument {
        val normalized = rawContent.removePrefix("\uFEFF")
            .replace("\r\n", "\n")
            .replace("\r", "\n")
        val format = detectFormat(fileName, normalized)
        return when (format) {
            SubtitleFormat.SRT -> parseSrt(normalized, fileName)
            SubtitleFormat.VTT -> parseVtt(normalized, fileName)
            SubtitleFormat.ASS, SubtitleFormat.SSA -> parseAssOrSsa(normalized, fileName, format)
            SubtitleFormat.TXT -> parseTxt(normalized, fileName)
        }
    }

    private fun parseSrt(content: String, fileName: String): SubtitleDocument {
        val blocks = content.trim().split(Regex("\n{2,}"))
        val cues = mutableListOf<SubtitleCue>()
        var autoIndex = 1

        for (block in blocks) {
            val lines = block.lines().map { it.trimEnd() }.filter { it.isNotBlank() }
            if (lines.isEmpty()) continue

            val timeLineIndex = lines.indexOfFirst { SRT_TIME_REGEX.containsMatchIn(it) }
            if (timeLineIndex == -1) continue

            val seqNum = if (timeLineIndex > 0) {
                lines[timeLineIndex - 1].trim().toIntOrNull() ?: autoIndex
            } else {
                autoIndex
            }
            val match = SRT_TIME_REGEX.find(lines[timeLineIndex]) ?: continue
            val startMs = toMillis(
                match.groupValues[1], match.groupValues[2], match.groupValues[3], match.groupValues[4]
            )
            val endMs = toMillis(
                match.groupValues[5], match.groupValues[6], match.groupValues[7], match.groupValues[8]
            )
            val textLines = lines.drop(timeLineIndex + 1)
            val rawText = textLines.joinToString("\n")
            cues.add(buildCue(seqNum, startMs, endMs, rawText))
            autoIndex = seqNum + 1
        }

        return SubtitleDocument(fileName = fileName, format = SubtitleFormat.SRT, cues = cues)
    }

    private fun parseVtt(content: String, fileName: String): SubtitleDocument {
        val blocks = content.trim().split(Regex("\n{2,}"))
        val headerParts = mutableListOf<String>()
        val cues = mutableListOf<SubtitleCue>()
        var index = 1

        for (block in blocks) {
            val trimmed = block.trim()
            if (trimmed.isEmpty()) continue
            if (trimmed.startsWith("WEBVTT", ignoreCase = true) ||
                trimmed.startsWith("NOTE", ignoreCase = true) ||
                trimmed.startsWith("STYLE", ignoreCase = true) ||
                trimmed.startsWith("REGION", ignoreCase = true)
            ) {
                headerParts.add(trimmed)
                continue
            }

            val lines = trimmed.lines()
            val timeIdx = lines.indexOfFirst {
                SRT_TIME_REGEX.containsMatchIn(it) || VTT_SHORT_TIME_REGEX.containsMatchIn(it)
            }
            if (timeIdx == -1) continue

            val timeLine = lines[timeIdx]
            val fullMatch = SRT_TIME_REGEX.find(timeLine)
            val shortMatch = if (fullMatch == null) VTT_SHORT_TIME_REGEX.find(timeLine) else null

            val (startMs, endMs, settings) = when {
                fullMatch != null -> Triple(
                    toMillis(fullMatch.groupValues[1], fullMatch.groupValues[2], fullMatch.groupValues[3], fullMatch.groupValues[4]),
                    toMillis(fullMatch.groupValues[5], fullMatch.groupValues[6], fullMatch.groupValues[7], fullMatch.groupValues[8]),
                    fullMatch.groupValues[9].trim()
                )
                shortMatch != null -> Triple(
                    toMillis("0", shortMatch.groupValues[1], shortMatch.groupValues[2], shortMatch.groupValues[3]),
                    toMillis("0", shortMatch.groupValues[4], shortMatch.groupValues[5], shortMatch.groupValues[6]),
                    shortMatch.groupValues[7].trim()
                )
                else -> continue
            }

            val seqNum = if (timeIdx > 0) lines[timeIdx - 1].trim().toIntOrNull() ?: index else index
            val rawText = lines.drop(timeIdx + 1).joinToString("\n")
            cues.add(buildCue(seqNum, startMs, endMs, rawText, vttSettings = settings))
            index++
        }

        val header = headerParts.joinToString("\n\n").ifBlank { "WEBVTT" }
        return SubtitleDocument(
            fileName = fileName,
            format = SubtitleFormat.VTT,
            originalHeader = header,
            cues = cues
        )
    }

    private fun parseAssOrSsa(
        content: String,
        fileName: String,
        format: SubtitleFormat
    ): SubtitleDocument {
        val lines = content.lines()
        val headerLines = mutableListOf<String>()
        val cues = mutableListOf<SubtitleCue>()
        var inEvents = false
        var columns = listOf("Layer", "Start", "End", "Style", "Name", "MarginL", "MarginR", "MarginV", "Effect", "Text")
        var index = 1

        for (line in lines) {
            val trimmed = line.trim()
            if (trimmed.equals("[Events]", ignoreCase = true)) {
                inEvents = true
                headerLines.add(line)
                continue
            }
            if (!inEvents) {
                headerLines.add(line)
                continue
            }
            if (trimmed.startsWith("Format:", ignoreCase = true)) {
                headerLines.add(line)
                columns = trimmed.substringAfter(":").split(",").map { it.trim() }
                continue
            }
            if (trimmed.startsWith("Dialogue:", ignoreCase = true)) {
                val payload = trimmed.substringAfter(":").trimStart()
                val parts = payload.split(",", limit = columns.size)
                if (parts.size < columns.size) continue

                val map = columns.mapIndexed { i, col -> col.lowercase(Locale.US) to parts[i] }.toMap()
                val startMs = parseAssTime(map["start"].orEmpty())
                val endMs = parseAssTime(map["end"].orEmpty())
                val rawText = map["text"].orEmpty()
                val leadingTags = LEADING_ASS_TAG_REGEX.find(rawText)?.groupValues?.getOrNull(1).orEmpty()
                val meta = AssEventMeta(
                    layerOrMarked = map["layer"] ?: map["marked"] ?: "0",
                    style = map["style"] ?: "Default",
                    actorName = map["name"] ?: "",
                    marginL = map["marginl"] ?: "0",
                    marginR = map["marginr"] ?: "0",
                    marginV = map["marginv"] ?: "0",
                    effect = map["effect"] ?: ""
                )
                cues.add(
                    buildCue(
                        index = index++,
                        startMs = startMs,
                        endMs = endMs,
                        rawText = rawText,
                        leadingAssTags = leadingTags,
                        assMeta = meta
                    )
                )
            } else if (trimmed.isNotEmpty() && !trimmed.startsWith("Comment:", ignoreCase = true)) {
                // Keep non-dialogue lines before any other section
                if (trimmed.startsWith("[")) inEvents = false
            }
        }

        return SubtitleDocument(
            fileName = fileName,
            format = format,
            originalHeader = headerLines.joinToString("\n"),
            cues = cues
        )
    }

    private fun parseTxt(content: String, fileName: String): SubtitleDocument {
        val nonBlankLines = content.lines().map { it.trim() }.filter { it.isNotEmpty() }
        val cues = mutableListOf<SubtitleCue>()
        val matchedTimestamps = nonBlankLines.map { line -> line to TXT_TIMESTAMP_REGEX.find(line) }
        val hasTimestamps = matchedTimestamps.count { it.second != null } >= (nonBlankLines.size / 2).coerceAtLeast(1)

        if (hasTimestamps) {
            matchedTimestamps.forEachIndexed { i, (line, match) ->
                if (match != null) {
                    val hours = match.groupValues[1].removeSuffix(":").ifBlank { "0" }
                    val minutes = match.groupValues[2]
                    val seconds = match.groupValues[3]
                    val millis = match.groupValues[4].ifBlank { "0" }
                    val startMs = toMillis(hours, minutes, seconds, millis)
                    val nextStart = matchedTimestamps.drop(i + 1)
                        .firstNotNullOfOrNull { (_, m) ->
                            m?.let {
                                toMillis(
                                    it.groupValues[1].removeSuffix(":").ifBlank { "0" },
                                    it.groupValues[2],
                                    it.groupValues[3],
                                    it.groupValues[4].ifBlank { "0" }
                                )
                            }
                        }
                    val endMs = (nextStart?.minus(50L) ?: (startMs + 3500L)).coerceAtLeast(startMs + 800L)
                    cues.add(buildCue(i + 1, startMs, endMs, match.groupValues[5].trim()))
                } else if (cues.isNotEmpty()) {
                    val prev = cues.removeAt(cues.lastIndex)
                    cues.add(prev.copy(originalRawText = "${prev.originalRawText}\n$line"))
                }
            }
        } else {
            var cursorMs = 0L
            nonBlankLines.forEachIndexed { idx, line ->
                val estDuration = (line.length * 65L).coerceIn(2200L, 6500L)
                cues.add(buildCue(idx + 1, cursorMs, cursorMs + estDuration, line))
                cursorMs += estDuration + 150L
            }
        }

        return SubtitleDocument(fileName = fileName, format = SubtitleFormat.TXT, cues = cues)
    }

    private fun buildCue(
        index: Int,
        startMs: Long,
        endMs: Long,
        rawText: String,
        leadingAssTags: String = "",
        assMeta: AssEventMeta? = null,
        vttSettings: String = ""
    ): SubtitleCue {
        val withoutLeadingAss = rawText.removePrefix(leadingAssTags).trimStart()
        val speakerMatch = SPEAKER_REGEX.find(withoutLeadingAss)
        val speaker = speakerMatch?.groupValues?.getOrNull(1)?.trim()
        val soundDescs = SOUND_DESC_REGEX.findAll(withoutLeadingAss)
            .map { it.value.trim() }
            .distinct()
            .toList()

        return SubtitleCue(
            index = index,
            startMs = startMs.coerceAtLeast(0L),
            endMs = endMs.coerceAtLeast(startMs + 100L),
            originalRawText = rawText,
            speakerLabel = speaker,
            soundDescriptions = soundDescs,
            leadingAssTags = leadingAssTags,
            assMeta = assMeta,
            vttSettings = vttSettings
        )
    }

    private fun toMillis(h: String, m: String, s: String, ms: String): Long {
        val hours = h.toLongOrNull() ?: 0L
        val mins = m.toLongOrNull() ?: 0L
        val secs = s.toLongOrNull() ?: 0L
        val paddedMs = ms.padEnd(3, '0').take(3).toLongOrNull() ?: 0L
        return ((hours * 3600L) + (mins * 60L) + secs) * 1000L + paddedMs
    }

    private fun parseAssTime(raw: String): Long {
        val parts = raw.trim().split(":")
        if (parts.size != 3) return 0L
        val h = parts[0].toLongOrNull() ?: 0L
        val m = parts[1].toLongOrNull() ?: 0L
        val secParts = parts[2].split(".")
        val s = secParts.getOrNull(0)?.toLongOrNull() ?: 0L
        val cs = secParts.getOrNull(1)?.padEnd(2, '0')?.take(2)?.toLongOrNull() ?: 0L
        return ((h * 3600L) + (m * 60L) + s) * 1000L + (cs * 10L)
    }
}

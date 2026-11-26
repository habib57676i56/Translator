package com.example.subtitles

object SubtitleSyncManager {

    /**
     * Returns all cues active at [playheadMs] after applying [syncOffsetMs].
     * Positive [syncOffsetMs] delays subtitles (shows them later);
     * Negative [syncOffsetMs] advances subtitles (shows them earlier).
     */
    fun findActiveCues(
        cues: List<SubtitleCue>,
        playheadMs: Long,
        syncOffsetMs: Long
    ): List<SubtitleCue> {
        if (cues.isEmpty()) return emptyList()
        val adjustedPlayhead = playheadMs - syncOffsetMs
        return cues.filter { cue ->
            adjustedPlayhead in cue.startMs..cue.endMs
        }
    }

    /**
     * Finds the index of the current or next upcoming cue for real-time lookahead translation.
     */
    fun findUpcomingCueIndex(
        cues: List<SubtitleCue>,
        playheadMs: Long,
        syncOffsetMs: Long
    ): Int {
        if (cues.isEmpty()) return -1
        val adjusted = playheadMs - syncOffsetMs
        val idx = cues.indexOfFirst { it.endMs >= adjusted }
        return if (idx == -1) cues.lastIndex else idx
    }

    /**
     * Permanently shifts all cue timestamps in a copy of [document] without mutating the original.
     */
    fun applyPermanentOffset(document: SubtitleDocument, offsetMs: Long): SubtitleDocument {
        if (offsetMs == 0L) return document
        val shifted = document.cues.map { cue ->
            val duration = (cue.endMs - cue.startMs).coerceAtLeast(200L)
            val newStart = (cue.startMs + offsetMs).coerceAtLeast(0L)
            cue.copy(startMs = newStart, endMs = newStart + duration)
        }
        return document.copy(cues = shifted)
    }
}

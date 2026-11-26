package com.example.subtitles

import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import androidx.core.content.FileProvider
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.util.Locale

object SubtitleExportManager {

    fun serialize(
        document: SubtitleDocument,
        targetFormat: SubtitleFormat = document.format,
        bilingual: Boolean = false,
        syncOffsetMs: Long = 0L
    ): String {
        val effectiveDoc = SubtitleSyncManager.applyPermanentOffset(document, syncOffsetMs)
        return when (targetFormat) {
            SubtitleFormat.SRT -> serializeSrt(effectiveDoc, bilingual)
            SubtitleFormat.VTT -> serializeVtt(effectiveDoc, bilingual)
            SubtitleFormat.ASS, SubtitleFormat.SSA -> serializeAssOrSsa(effectiveDoc, targetFormat, bilingual)
            SubtitleFormat.TXT -> serializeTxt(effectiveDoc, bilingual)
        }
    }

    private fun resolveCueText(cue: SubtitleCue, bilingual: Boolean, assNewline: Boolean): String {
        val translated = cue.translatedText.ifBlank { cue.originalRawText }
        val combined = if (bilingual && cue.translatedText.isNotBlank() && cue.cleanOriginalForDisplay != cue.cleanTranslatedForDisplay) {
            if (assNewline) {
                "${cue.originalRawText.replace("\n", "\\N")}\\N${translated.replace("\n", "\\N")}"
            } else {
                "${cue.originalRawText}\n$translated"
            }
        } else {
            if (assNewline) translated.replace("\n", "\\N") else translated.replace("\\N", "\n")
        }
        return if (assNewline && cue.leadingAssTags.isNotEmpty() && !combined.startsWith(cue.leadingAssTags)) {
            "${cue.leadingAssTags}$combined"
        } else {
            combined
        }
    }

    private fun serializeSrt(doc: SubtitleDocument, bilingual: Boolean): String {
        return buildString {
            doc.cues.forEachIndexed { idx, cue ->
                val num = if (cue.index > 0) cue.index else idx + 1
                append(num).append('\n')
                append(formatSrtTime(cue.startMs))
                    .append(" --> ")
                    .append(formatSrtTime(cue.endMs))
                    .append('\n')
                append(resolveCueText(cue, bilingual, assNewline = false))
                append("\n\n")
            }
        }
    }

    private fun serializeVtt(doc: SubtitleDocument, bilingual: Boolean): String {
        val header = doc.originalHeader.ifBlank { "WEBVTT" }
        return buildString {
            append(header).append("\n\n")
            doc.cues.forEach { cue ->
                append(formatVttTime(cue.startMs))
                    .append(" --> ")
                    .append(formatVttTime(cue.endMs))
                if (cue.vttSettings.isNotBlank()) {
                    append(' ').append(cue.vttSettings)
                }
                append('\n')
                append(resolveCueText(cue, bilingual, assNewline = false))
                append("\n\n")
            }
        }
    }

    private fun serializeAssOrSsa(
        doc: SubtitleDocument,
        format: SubtitleFormat,
        bilingual: Boolean
    ): String {
        val defaultHeader = if (format == SubtitleFormat.SSA) {
            """
            [Script Info]
            Title: ${doc.fileName}
            ScriptType: v4.00
            
            [V4 Styles]
            Format: Name, Fontname, Fontsize, PrimaryColour, SecondaryColour, TertiaryColour, BackColour, Bold, Italic, BorderStyle, Outline, Shadow, Alignment, MarginL, MarginR, MarginV, AlphaLevel, Encoding
            Style: Default,Arial,20,16777215,65535,65535,0,0,0,1,2,2,2,10,10,10,0,1
            
            [Events]
            Format: Marked, Start, End, Style, Name, MarginL, MarginR, MarginV, Effect, Text
            """.trimIndent()
        } else {
            """
            [Script Info]
            Title: ${doc.fileName}
            ScriptType: v4.00+
            
            [V4+ Styles]
            Format: Name, Fontname, Fontsize, PrimaryColour, SecondaryColour, OutlineColour, BackColour, Bold, Italic, Underline, StrikeOut, ScaleX, ScaleY, Spacing, Angle, BorderStyle, Outline, Shadow, Alignment, MarginL, MarginR, MarginV, Encoding
            Style: Default,Arial,20,&H00FFFFFF,&H0000FFFF,&H00000000,&H64000000,0,0,0,0,100,100,0,0,1,2,1,2,10,10,10,1
            
            [Events]
            Format: Layer, Start, End, Style, Name, MarginL, MarginR, MarginV, Effect, Text
            """.trimIndent()
        }

        val header = if (doc.format == SubtitleFormat.ASS || doc.format == SubtitleFormat.SSA) {
            doc.originalHeader.ifBlank { defaultHeader }
        } else {
            defaultHeader
        }

        return buildString {
            append(header).append('\n')
            doc.cues.forEach { cue ->
                val m = cue.assMeta ?: AssEventMeta()
                val text = resolveCueText(cue, bilingual, assNewline = true)
                append("Dialogue: ")
                    .append(m.layerOrMarked).append(',')
                    .append(formatAssTime(cue.startMs)).append(',')
                    .append(formatAssTime(cue.endMs)).append(',')
                    .append(m.style).append(',')
                    .append(m.actorName).append(',')
                    .append(m.marginL).append(',')
                    .append(m.marginR).append(',')
                    .append(m.marginV).append(',')
                    .append(m.effect).append(',')
                    .append(text).append('\n')
            }
        }
    }

    private fun serializeTxt(doc: SubtitleDocument, bilingual: Boolean): String {
        return buildString {
            doc.cues.forEach { cue ->
                append('[').append(formatTxtTime(cue.startMs)).append("] ")
                append(resolveCueText(cue, bilingual, assNewline = false).replace("\n", " "))
                append('\n')
            }
        }
    }

    suspend fun saveToDownloads(
        context: Context,
        document: SubtitleDocument,
        targetFormat: SubtitleFormat,
        targetLangCode: String,
        bilingual: Boolean,
        syncOffsetMs: Long
    ): Pair<File, String> = withContext(Dispatchers.IO) {
        val content = serialize(document, targetFormat, bilingual, syncOffsetMs)
        val base = document.fileName.substringBeforeLast('.')
            .replace(Regex("[^\\p{L}\\p{N}_\\- ]"), "")
            .trim()
            .ifBlank { "subtitles" }
        val suffix = if (bilingual) "${targetLangCode}_bilingual" else targetLangCode
        val outFileName = "${base}_${suffix}.${targetFormat.ext}"

        // Always keep an app-private copy for FileProvider sharing without touching original file
        val localDir = File(context.filesDir, "subtitles").apply { mkdirs() }
        val localCopy = File(localDir, outFileName)
        localCopy.writeText(content, Charsets.UTF_8)

        val displayLocation = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            val values = ContentValues().apply {
                put(MediaStore.Downloads.DISPLAY_NAME, outFileName)
                put(MediaStore.Downloads.MIME_TYPE, targetFormat.mimeType)
                put(MediaStore.Downloads.RELATIVE_PATH, "${Environment.DIRECTORY_DOWNLOADS}/SadaSubtitles")
                put(MediaStore.Downloads.IS_PENDING, 1)
            }
            val resolver = context.contentResolver
            val uri = resolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values)
            if (uri != null) {
                resolver.openOutputStream(uri)?.use { out ->
                    out.write(content.toByteArray(Charsets.UTF_8))
                }
                values.clear()
                values.put(MediaStore.Downloads.IS_PENDING, 0)
                resolver.update(uri, values, null, null)
                "Downloads/SadaSubtitles/$outFileName"
            } else {
                localCopy.absolutePath
            }
        } else {
            val dir = context.getExternalFilesDir(Environment.DIRECTORY_DOWNLOADS) ?: localDir
            dir.mkdirs()
            val outFile = File(dir, outFileName)
            outFile.writeText(content, Charsets.UTF_8)
            outFile.absolutePath
        }

        localCopy to displayLocation
    }

    fun shareSubtitleFile(context: Context, file: File, format: SubtitleFormat) {
        val uri = FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", file)
        val intent = Intent(Intent.ACTION_SEND).apply {
            type = format.mimeType
            putExtra(Intent.EXTRA_STREAM, uri)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        context.startActivity(
            Intent.createChooser(intent, "مشاركة ملف الترجمة").apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
        )
    }

    fun formatSrtTime(ms: Long): String {
        val c = ms.coerceAtLeast(0L)
        val h = c / 3_600_000L
        val m = (c % 3_600_000L) / 60_000L
        val s = (c % 60_000L) / 1000L
        val rem = c % 1000L
        return String.format(Locale.US, "%02d:%02d:%02d,%03d", h, m, s, rem)
    }

    fun formatVttTime(ms: Long): String {
        val c = ms.coerceAtLeast(0L)
        val h = c / 3_600_000L
        val m = (c % 3_600_000L) / 60_000L
        val s = (c % 60_000L) / 1000L
        val rem = c % 1000L
        return String.format(Locale.US, "%02d:%02d:%02d.%03d", h, m, s, rem)
    }

    fun formatAssTime(ms: Long): String {
        val c = ms.coerceAtLeast(0L)
        val h = c / 3_600_000L
        val m = (c % 3_600_000L) / 60_000L
        val s = (c % 60_000L) / 1000L
        val cs = (c % 1000L) / 10L
        return String.format(Locale.US, "%d:%02d:%02d.%02d", h, m, s, cs)
    }

    fun formatTxtTime(ms: Long): String {
        val c = ms.coerceAtLeast(0L)
        val h = c / 3_600_000L
        val m = (c % 3_600_000L) / 60_000L
        val s = (c % 60_000L) / 1000L
        return if (h > 0) {
            String.format(Locale.US, "%02d:%02d:%02d", h, m, s)
        } else {
            String.format(Locale.US, "%02d:%02d", m, s)
        }
    }
}

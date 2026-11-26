package com.example.media

import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import android.media.MediaMetadataRetriever
import android.media.MediaMuxer
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import android.provider.OpenableColumns
import android.util.Log
import androidx.core.content.FileProvider
import com.example.data.DubSegment
import com.example.data.SpeakerGender
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.nio.ByteBuffer
import java.util.Locale

private const val TAG = "VideoMediaHelper"

data class VideoMetadata(
    val durationMs: Long,
    val width: Int,
    val height: Int,
    val hasAudio: Boolean
)

data class ExtractedAiMedia(
    val file: File,
    val mimeType: String,
    val isTemporary: Boolean
)

object VideoMediaHelper {

    suspend fun copyUriToLocalVideo(context: Context, uri: Uri): Pair<File, String> = withContext(Dispatchers.IO) {
        val displayName = queryDisplayName(context, uri) ?: "video_${System.currentTimeMillis()}.mp4"
        val safeName = displayName.replace(Regex("[^\\p{L}\\p{N}._\\- ]"), "_")
        val ext = safeName.substringAfterLast('.', "mp4").lowercase(Locale.US)
        val outDir = File(context.filesDir, "videos").apply { mkdirs() }
        val target = File(outDir, "${System.currentTimeMillis()}_$safeName".let {
            if (it.endsWith(".$ext")) it else "$it.$ext"
        })
        context.contentResolver.openInputStream(uri)?.use { input ->
            target.outputStream().use { output ->
                input.copyTo(output, bufferSize = 64 * 1024)
            }
        } ?: throw IllegalStateException("تعذر قراءة ملف الفيديو المختار.")
        target to displayName.substringBeforeLast('.')
    }

    fun queryDisplayName(context: Context, uri: Uri): String? {
        return runCatching {
            context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
                if (c.moveToFirst()) c.getString(0) else null
            }
        }.getOrNull()
    }

    fun getVideoMetadata(file: File): VideoMetadata {
        val retriever = MediaMetadataRetriever()
        return try {
            retriever.setDataSource(file.absolutePath)
            val duration = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull() ?: 0L
            val width = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_WIDTH)?.toIntOrNull() ?: 0
            val height = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_HEIGHT)?.toIntOrNull() ?: 0
            val hasAudio = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_HAS_AUDIO) != null
            VideoMetadata(duration, width, height, hasAudio)
        } catch (e: Exception) {
            Log.w(TAG, "Failed reading video metadata", e)
            VideoMetadata(0L, 0, 0, true)
        } finally {
            runCatching { retriever.release() }
        }
    }

    /**
     * Extracts ONLY the audio track from the video into a compact .m4a file so AI analysis
     * stays far below the 20MB inline data limit and completes much faster.
     */
    suspend fun extractAudioTrackForAi(context: Context, videoFile: File): ExtractedAiMedia = withContext(Dispatchers.IO) {
        val extractor = MediaExtractor()
        val tempAudio = File(context.cacheDir, "ai_audio_${System.currentTimeMillis()}.m4a")
        try {
            extractor.setDataSource(videoFile.absolutePath)
            var audioTrackIndex = -1
            var audioFormat: MediaFormat? = null
            for (i in 0 until extractor.trackCount) {
                val fmt = extractor.getTrackFormat(i)
                val mime = fmt.getString(MediaFormat.KEY_MIME).orEmpty()
                if (mime.startsWith("audio/")) {
                    audioTrackIndex = i
                    audioFormat = fmt
                    break
                }
            }

            if (audioTrackIndex >= 0 && audioFormat != null) {
                val mime = audioFormat.getString(MediaFormat.KEY_MIME).orEmpty()
                if (mime == MediaFormat.MIMETYPE_AUDIO_AAC || mime == "audio/mp4a-latm" || mime == MediaFormat.MIMETYPE_AUDIO_MPEG) {
                    extractor.selectTrack(audioTrackIndex)
                    val muxer = MediaMuxer(tempAudio.absolutePath, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)
                    try {
                        val muxTrack = muxer.addTrack(audioFormat)
                        muxer.start()
                        val maxSize = if (audioFormat.containsKey(MediaFormat.KEY_MAX_INPUT_SIZE)) {
                            audioFormat.getInteger(MediaFormat.KEY_MAX_INPUT_SIZE).coerceAtLeast(256 * 1024)
                        } else {
                            256 * 1024
                        }
                        val buffer = ByteBuffer.allocate(maxSize)
                        val info = MediaCodec.BufferInfo()
                        // Cap extracted audio size at ~15MB (~15 minutes of AAC audio)
                        var writtenBytes = 0L
                        while (writtenBytes < 15L * 1024L * 1024L) {
                            val sampleSize = extractor.readSampleData(buffer, 0)
                            if (sampleSize < 0) break
                            info.offset = 0
                            info.size = sampleSize
                            info.presentationTimeUs = extractor.sampleTime.coerceAtLeast(0L)
                            info.flags = if ((extractor.sampleFlags and MediaExtractor.SAMPLE_FLAG_SYNC) != 0) {
                                MediaCodec.BUFFER_FLAG_KEY_FRAME
                            } else {
                                0
                            }
                            muxer.writeSampleData(muxTrack, buffer, info)
                            writtenBytes += sampleSize
                            extractor.advance()
                        }
                        muxer.stop()
                    } finally {
                        runCatching { muxer.release() }
                    }
                    if (tempAudio.exists() && tempAudio.length() in 1024L..(18L * 1024L * 1024L)) {
                        return@withContext ExtractedAiMedia(tempAudio, "audio/mp4", isTemporary = true)
                    }
                }
            }
        } catch (e: Exception) {
            Log.w(TAG, "Audio-only extraction fallback to video file", e)
            runCatching { tempAudio.delete() }
        } finally {
            runCatching { extractor.release() }
        }

        ExtractedAiMedia(videoFile, "video/mp4", isTemporary = false)
    }

    /**
     * Checks whether the MP4/MKV file contains an embedded text/subtitle track and extracts timed segments.
     */
    suspend fun extractEmbeddedSubtitles(videoFile: File): List<DubSegment> = withContext(Dispatchers.IO) {
        val extractor = MediaExtractor()
        val result = mutableListOf<DubSegment>()
        try {
            extractor.setDataSource(videoFile.absolutePath)
            var subTrack = -1
            for (i in 0 until extractor.trackCount) {
                val mime = extractor.getTrackFormat(i).getString(MediaFormat.KEY_MIME).orEmpty()
                if (mime.startsWith("text/") || mime.contains("subrip") || mime.contains("vtt") || mime.contains("tx3g")) {
                    subTrack = i
                    break
                }
            }
            if (subTrack < 0) return@withContext emptyList()
            extractor.selectTrack(subTrack)
            val buffer = ByteBuffer.allocate(64 * 1024)
            var id = 1
            while (true) {
                val size = extractor.readSampleData(buffer, 0)
                if (size < 0) break
                val startMs = (extractor.sampleTime / 1000L).coerceAtLeast(0L)
                val bytes = ByteArray(size)
                buffer.position(0)
                buffer.get(bytes)
                // tx3g samples have a 2-byte big-endian text length prefix
                val rawText = if (size > 2 && ((bytes[0].toInt() and 0xFF) shl 8 or (bytes[1].toInt() and 0xFF)) == size - 2) {
                    String(bytes, 2, size - 2, Charsets.UTF_8)
                } else {
                    String(bytes, Charsets.UTF_8)
                }.replace(Regex("[\\x00-\\x08\\x0B\\x0C\\x0E-\\x1F]"), "").trim()

                if (rawText.isNotBlank()) {
                    result.add(
                        DubSegment(
                            id = id++,
                            startMs = startMs,
                            endMs = startMs + 3200L,
                            originalText = rawText,
                            translatedText = "",
                            speakerName = "الراوي",
                            speakerGender = SpeakerGender.NARRATOR
                        )
                    )
                }
                extractor.advance()
            }
            // Refine endMs based on next cue startMs
            for (i in 0 until result.lastIndex) {
                val nextStart = result[i + 1].startMs
                if (nextStart > result[i].startMs + 400L) {
                    result[i] = result[i].copy(endMs = (nextStart - 80L).coerceAtMost(result[i].startMs + 6000L))
                }
            }
        } catch (e: Exception) {
            Log.w(TAG, "No readable embedded subtitle track", e)
        } finally {
            runCatching { extractor.release() }
        }
        result
    }

    suspend fun saveVideoToGallery(context: Context, videoFile: File, title: String): String = withContext(Dispatchers.IO) {
        val safeTitle = title.replace(Regex("[^\\p{L}\\p{N}_\\- ]"), "").trim().ifBlank { "SadaDub_Video" }
        val fileName = "${safeTitle}_dubbed_${System.currentTimeMillis() % 10000}.mp4"

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            val values = ContentValues().apply {
                put(MediaStore.Video.Media.DISPLAY_NAME, fileName)
                put(MediaStore.Video.Media.MIME_TYPE, "video/mp4")
                put(MediaStore.Video.Media.RELATIVE_PATH, "${Environment.DIRECTORY_MOVIES}/SadaDub")
                put(MediaStore.Video.Media.IS_PENDING, 1)
            }
            val resolver = context.contentResolver
            val uri = resolver.insert(MediaStore.Video.Media.EXTERNAL_CONTENT_URI, values)
                ?: throw IllegalStateException("تعذر إنشاء ملف الفيديو في المعرض.")
            resolver.openOutputStream(uri)?.use { out ->
                videoFile.inputStream().use { inp -> inp.copyTo(out, 64 * 1024) }
            }
            values.clear()
            values.put(MediaStore.Video.Media.IS_PENDING, 0)
            resolver.update(uri, values, null, null)
            "Movies/SadaDub/$fileName"
        } else {
            val dir = context.getExternalFilesDir(Environment.DIRECTORY_MOVIES) ?: context.filesDir
            dir.mkdirs()
            val out = File(dir, fileName)
            videoFile.copyTo(out, overwrite = true)
            out.absolutePath
        }
    }

    suspend fun exportSrtToDownloads(context: Context, segments: List<DubSegment>, title: String): Pair<File, String> =
        withContext(Dispatchers.IO) {
            val safeTitle = title.replace(Regex("[^\\p{L}\\p{N}_\\- ]"), "").trim().ifBlank { "SadaDub" }
            val fileName = "${safeTitle}_dubbed.srt"
            val srtContent = buildSrtString(segments)

            val localDir = File(context.filesDir, "subtitles").apply { mkdirs() }
            val localFile = File(localDir, fileName)
            localFile.writeText(srtContent, Charsets.UTF_8)

            val location = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                val values = ContentValues().apply {
                    put(MediaStore.Downloads.DISPLAY_NAME, fileName)
                    put(MediaStore.Downloads.MIME_TYPE, "application/x-subrip")
                    put(MediaStore.Downloads.RELATIVE_PATH, "${Environment.DIRECTORY_DOWNLOADS}/SadaDub")
                    put(MediaStore.Downloads.IS_PENDING, 1)
                }
                val resolver = context.contentResolver
                val uri = resolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values)
                if (uri != null) {
                    resolver.openOutputStream(uri)?.use { it.write(srtContent.toByteArray(Charsets.UTF_8)) }
                    values.clear()
                    values.put(MediaStore.Downloads.IS_PENDING, 0)
                    resolver.update(uri, values, null, null)
                    "Downloads/SadaDub/$fileName"
                } else {
                    localFile.absolutePath
                }
            } else {
                val dir = context.getExternalFilesDir(Environment.DIRECTORY_DOWNLOADS) ?: localDir
                dir.mkdirs()
                val out = File(dir, fileName)
                out.writeText(srtContent, Charsets.UTF_8)
                out.absolutePath
            }
            localFile to location
        }

    fun buildSrtString(segments: List<DubSegment>): String {
        return buildString {
            segments.forEachIndexed { index, seg ->
                append(index + 1).append('\n')
                append(formatSrtTimestamp(seg.startMs))
                    .append(" --> ")
                    .append(formatSrtTimestamp(seg.endMs))
                    .append('\n')
                append(seg.translatedText.ifBlank { seg.originalText }).append("\n\n")
            }
        }
    }

    fun formatSrtTimestamp(ms: Long): String {
        val c = ms.coerceAtLeast(0L)
        val h = c / 3_600_000L
        val m = (c % 3_600_000L) / 60_000L
        val s = (c % 60_000L) / 1000L
        val rem = c % 1000L
        return String.format(Locale.US, "%02d:%02d:%02d,%03d", h, m, s, rem)
    }

    fun shareFile(context: Context, file: File, mimeType: String, chooserTitle: String) {
        val uri = FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", file)
        val intent = Intent(Intent.ACTION_SEND).apply {
            type = mimeType
            putExtra(Intent.EXTRA_STREAM, uri)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        context.startActivity(
            Intent.createChooser(intent, chooserTitle).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
        )
    }
}

package com.example.media

import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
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
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream
import java.nio.ByteBuffer
import java.util.Locale

private const val TAG = "VideoMediaHelper"
private const val MAX_AI_MEDIA_BYTES = 18 * 1024 * 1024

data class VideoMetadata(
    val title: String,
    val filePath: String,
    val durationMs: Long,
    val width: Int,
    val height: Int,
    val fileSizeBytes: Long,
    val thumbnail: Bitmap?
)

data class ExtractedAiMedia(
    val bytes: ByteArray,
    val mimeType: String
)

object VideoMediaHelper {

    fun getStudioVideosDir(context: Context): File {
        return File(context.filesDir, "studio_videos").apply { mkdirs() }
    }

    fun getDubbedVideosDir(context: Context): File {
        return File(context.filesDir, "dubbed_videos").apply { mkdirs() }
    }

    fun getSubtitlesDir(context: Context): File {
        return File(context.filesDir, "subtitles").apply { mkdirs() }
    }

    suspend fun importVideoFromUri(context: Context, uri: Uri): VideoMetadata =
        withContext(Dispatchers.IO) {
            val displayName = resolveDisplayName(context, uri)
                ?: "فيديو_${System.currentTimeMillis() % 10000}"
            val safeFileName = "video_${System.currentTimeMillis()}.mp4"
            val targetFile = File(getStudioVideosDir(context), safeFileName)

            context.contentResolver.openInputStream(uri)?.use { input ->
                FileOutputStream(targetFile).use { output ->
                    input.copyTo(output, bufferSize = 64 * 1024)
                }
            } ?: throw IllegalStateException("تعذر قراءة ملف الفيديو المختار.")

            if (!targetFile.exists() || targetFile.length() == 0L) {
                throw IllegalStateException("ملف الفيديو فارغ أو غير صالح.")
            }

            extractMetadata(targetFile.absolutePath, displayName.substringBeforeLast("."))
        }

    suspend fun extractMetadata(filePath: String, customTitle: String? = null): VideoMetadata =
        withContext(Dispatchers.IO) {
            val file = File(filePath)
            val retriever = MediaMetadataRetriever()
            var durationMs = 0L
            var width = 0
            var height = 0
            var thumbnail: Bitmap? = null

            try {
                retriever.setDataSource(filePath)
                durationMs = retriever.extractMetadata(
                    MediaMetadataRetriever.METADATA_KEY_DURATION
                )?.toLongOrNull() ?: 0L
                width = retriever.extractMetadata(
                    MediaMetadataRetriever.METADATA_KEY_VIDEO_WIDTH
                )?.toIntOrNull() ?: 0
                height = retriever.extractMetadata(
                    MediaMetadataRetriever.METADATA_KEY_VIDEO_HEIGHT
                )?.toIntOrNull() ?: 0
                thumbnail = retriever.getFrameAtTime(
                    (durationMs * 500L).coerceAtMost(2_000_000L),
                    MediaMetadataRetriever.OPTION_CLOSEST_SYNC
                )
            } catch (e: Exception) {
                Log.w(TAG, "Metadata retrieval partial failure for $filePath", e)
            } finally {
                runCatching { retriever.release() }
            }

            VideoMetadata(
                title = customTitle?.ifBlank { null } ?: file.nameWithoutExtension,
                filePath = filePath,
                durationMs = durationMs,
                width = width,
                height = height,
                fileSizeBytes = file.length(),
                thumbnail = thumbnail
            )
        }

    suspend fun extractAudioForAi(context: Context, videoPath: String): ExtractedAiMedia =
        withContext(Dispatchers.IO) {
            val sourceFile = File(videoPath)
            if (!sourceFile.exists()) {
                throw IllegalStateException("ملف الفيديو غير موجود على الجهاز.")
            }

            // Try fast audio-only demux into compact .m4a so even huge HD videos fit under 18MB
            val tempAudio = File(context.cacheDir, "ai_audio_${System.currentTimeMillis()}.m4a")
            try {
                val extracted = demuxAudioTrackToM4a(videoPath, tempAudio)
                if (extracted && tempAudio.exists() && tempAudio.length() in 1024L..MAX_AI_MEDIA_BYTES) {
                    val bytes = tempAudio.readBytes()
                    return@withContext ExtractedAiMedia(bytes = bytes, mimeType = "audio/mp4")
                }
            } catch (e: Exception) {
                Log.w(TAG, "Audio-only demux fallback to full video", e)
            } finally {
                runCatching { tempAudio.delete() }
            }

            // Fallback: send original video bytes if within inline limit
            if (sourceFile.length() <= MAX_AI_MEDIA_BYTES) {
                return@withContext ExtractedAiMedia(
                    bytes = sourceFile.readBytes(),
                    mimeType = "video/mp4"
                )
            }

            throw IllegalStateException(
                "تعذر استخراج مسار صوتي مضغوط والفيديو أكبر من 18 ميجابايت. جرّب فيديو بصيغة MP4 أو بمدة أقصر."
            )
        }

    private fun demuxAudioTrackToM4a(videoPath: String, outputM4a: File): Boolean {
        val extractor = MediaExtractor()
        var muxer: MediaMuxer? = null
        return try {
            extractor.setDataSource(videoPath)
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
            if (audioTrackIndex == -1 || audioFormat == null) return false

            val mime = audioFormat.getString(MediaFormat.KEY_MIME).orEmpty()
            // MediaMuxer MPEG_4 reliably supports AAC/MP4A audio tracks
            if (!mime.contains("mp4a") && !mime.contains("aac")) {
                return false
            }

            extractor.selectTrack(audioTrackIndex)
            muxer = MediaMuxer(outputM4a.absolutePath, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)
            val muxTrack = muxer.addTrack(audioFormat)
            muxer.start()

            val buffer = ByteBuffer.allocate(256 * 1024)
            val bufferInfo = MediaCodec.BufferInfo()
            while (true) {
                val sampleSize = extractor.readSampleData(buffer, 0)
                if (sampleSize < 0) break
                bufferInfo.offset = 0
                bufferInfo.size = sampleSize
                bufferInfo.presentationTimeUs = extractor.sampleTime
                bufferInfo.flags = extractor.sampleFlags
                muxer.writeSampleData(muxTrack, buffer, bufferInfo)
                extractor.advance()
            }
            true
        } catch (e: Exception) {
            Log.w(TAG, "demuxAudioTrackToM4a failed", e)
            false
        } finally {
            runCatching { muxer?.stop() }
            runCatching { muxer?.release() }
            runCatching { extractor.release() }
        }
    }

    suspend fun saveVideoToGallery(
        context: Context,
        sourceFile: File,
        displayTitle: String
    ): String = withContext(Dispatchers.IO) {
        if (!sourceFile.exists()) {
            throw IllegalStateException("ملف الفيديو غير موجود للحفظ.")
        }
        val cleanTitle = displayTitle.replace(Regex("[^\\p{L}\\p{N}_\\- ]"), "").trim()
            .ifBlank { "SadaDub_${System.currentTimeMillis()}" }
        val fileName = "${cleanTitle}_${System.currentTimeMillis() % 10000}.mp4"

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            val values = ContentValues().apply {
                put(MediaStore.Video.Media.DISPLAY_NAME, fileName)
                put(MediaStore.Video.Media.MIME_TYPE, "video/mp4")
                put(MediaStore.Video.Media.RELATIVE_PATH, "${Environment.DIRECTORY_MOVIES}/SadaDub")
                put(MediaStore.Video.Media.IS_PENDING, 1)
            }
            val resolver = context.contentResolver
            val itemUri = resolver.insert(MediaStore.Video.Media.EXTERNAL_CONTENT_URI, values)
                ?: throw IllegalStateException("تعذر إنشاء ملف في معرض الفيديوهات.")
            resolver.openOutputStream(itemUri)?.use { out ->
                sourceFile.inputStream().use { input -> input.copyTo(out, 64 * 1024) }
            } ?: throw IllegalStateException("تعذر الكتابة إلى معرض الفيديوهات.")

            values.clear()
            values.put(MediaStore.Video.Media.IS_PENDING, 0)
            resolver.update(itemUri, values, null, null)
            "Movies/SadaDub/$fileName"
        } else {
            val dir = context.getExternalFilesDir(Environment.DIRECTORY_MOVIES)
                ?: getDubbedVideosDir(context)
            dir.mkdirs()
            val outFile = File(dir, fileName)
            sourceFile.copyTo(outFile, overwrite = true)
            outFile.absolutePath
        }
    }

    fun generateSrtContent(segments: List<DubSegment>): String {
        val sb = StringBuilder()
        segments.forEachIndexed { index, seg ->
            sb.append(index + 1).append('\n')
            sb.append(formatSrtTimestamp(seg.startMs))
                .append(" --> ")
                .append(formatSrtTimestamp(seg.endMs))
                .append('\n')
            sb.append(seg.translatedText.trim()).append("\n\n")
        }
        return sb.toString()
    }

    suspend fun saveSrtFile(context: Context, title: String, segments: List<DubSegment>): File =
        withContext(Dispatchers.IO) {
            val clean = title.replace(Regex("[^\\p{L}\\p{N}_\\- ]"), "").trim()
                .ifBlank { "subtitles" }
            val file = File(getSubtitlesDir(context), "${clean}_${System.currentTimeMillis() % 10000}.srt")
            file.writeText(generateSrtContent(segments), Charsets.UTF_8)
            file
        }

    fun shareFile(context: Context, file: File, mimeType: String, chooserTitle: String) {
        val uri = FileProvider.getUriForFile(
            context,
            "${context.packageName}.fileprovider",
            file
        )
        val shareIntent = Intent(Intent.ACTION_SEND).apply {
            type = mimeType
            putExtra(Intent.EXTRA_STREAM, uri)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        val chooser = Intent.createChooser(shareIntent, chooserTitle).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        context.startActivity(chooser)
    }

    private fun resolveDisplayName(context: Context, uri: Uri): String? {
        return runCatching {
            context.contentResolver.query(uri, null, null, null, null)?.use { cursor ->
                val nameIndex = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                if (cursor.moveToFirst() && nameIndex >= 0) cursor.getString(nameIndex) else null
            }
        }.getOrNull()
    }

    private fun formatSrtTimestamp(ms: Long): String {
        val clamped = ms.coerceAtLeast(0L)
        val hours = clamped / 3_600_000L
        val minutes = (clamped % 3_600_000L) / 60_000L
        val seconds = (clamped % 60_000L) / 1000L
        val millis = clamped % 1000L
        return String.format(Locale.US, "%02d:%02d:%02d,%03d", hours, minutes, seconds, millis)
    }
}

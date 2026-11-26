package com.example.media

import android.content.Context
import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaExtractor
import android.media.MediaFormat
import android.media.MediaMetadataRetriever
import android.media.MediaMuxer
import android.os.Bundle
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import android.util.Log
import com.example.data.DubLanguage
import com.example.data.DubSegment
import com.example.data.VoiceStyle
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.Locale
import kotlin.coroutines.coroutineContext
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.tanh

private const val TAG = "DubbingAudioEngine"
private const val TARGET_SAMPLE_RATE = 44100
private const val TARGET_BIT_RATE = 128_000
private const val MAX_MIX_DURATION_MS = 8 * 60 * 1000L // Safe upper cap (~42MB mono PCM)

sealed interface DubbingProgress {
    data class Synthesizing(val current: Int, val total: Int) : DubbingProgress
    data class Mixing(val percent: Int) : DubbingProgress
    data object RenderingVideo : DubbingProgress
}

class DubbingAudioEngine(private val context: Context) {

    @Volatile
    private var previewTts: TextToSpeech? = null
    private var previewReady = false

    fun speakPreview(
        text: String,
        language: DubLanguage,
        voiceStyle: VoiceStyle,
        speakerGender: String
    ) {
        if (text.isBlank()) return
        val existing = previewTts
        if (existing != null && previewReady) {
            applyVoiceParams(existing, language, voiceStyle, speakerGender, voiceStyle.baseSpeed)
            existing.speak(text, TextToSpeech.QUEUE_FLUSH, null, "preview_${System.currentTimeMillis()}")
            return
        }

        previewTts = TextToSpeech(context.applicationContext) { status ->
            if (status == TextToSpeech.SUCCESS) {
                previewReady = true
                previewTts?.let { engine ->
                    applyVoiceParams(engine, language, voiceStyle, speakerGender, voiceStyle.baseSpeed)
                    engine.speak(text, TextToSpeech.QUEUE_FLUSH, null, "preview_${System.currentTimeMillis()}")
                }
            }
        }
    }

    fun stopPreview() {
        runCatching { previewTts?.stop() }
    }

    fun release() {
        runCatching {
            previewTts?.stop()
            previewTts?.shutdown()
            previewTts = null
            previewReady = false
        }
    }

    suspend fun createDubbedVideo(
        sourceVideoPath: String,
        videoDurationMs: Long,
        segments: List<DubSegment>,
        targetLanguage: DubLanguage,
        voiceStyle: VoiceStyle,
        originalVolume: Float,
        dubbedVolume: Float,
        onProgress: (DubbingProgress) -> Unit
    ): File = withContext(Dispatchers.IO) {
        if (segments.isEmpty()) {
            throw IllegalStateException("لا توجد مقاطع نصية للدبلجة.")
        }

        val effectiveDurationMs = videoDurationMs.coerceIn(2_000L, MAX_MIX_DURATION_MS)
        val totalSamples = ((effectiveDurationMs * TARGET_SAMPLE_RATE) / 1000L).toInt()
        val tempFiles = mutableListOf<File>()

        try {
            // 1. Synthesize each translated segment into a real WAV file with synced speed & gender pitch
            val synthesizedClips = synthesizeSegments(
                segments = segments,
                language = targetLanguage,
                voiceStyle = voiceStyle,
                tempFiles = tempFiles,
                onProgress = onProgress
            )

            // 2. Decode original video audio track into 44.1kHz mono PCM
            onProgress(DubbingProgress.Mixing(15))
            val basePcm = decodeOriginalAudioToMono44k(sourceVideoPath, totalSamples)
            coroutineContext.ensureActive()

            // 3. Mix dubbed speech onto basePcm with smooth Auto-Ducking envelope
            onProgress(DubbingProgress.Mixing(50))
            val mixedPcm = mixWithAutoDucking(
                originalPcm = basePcm,
                clips = synthesizedClips,
                originalVolume = originalVolume.coerceIn(0f, 1f),
                dubbedVolume = dubbedVolume.coerceIn(0f, 1.5f)
            )
            coroutineContext.ensureActive()

            // 4. Encode mixed PCM to AAC (.m4a)
            onProgress(DubbingProgress.Mixing(80))
            val mixedAudioFile = File(context.cacheDir, "mixed_dub_${System.currentTimeMillis()}.m4a")
            tempFiles.add(mixedAudioFile)
            encodeMonoPcmToM4a(mixedPcm, mixedAudioFile)

            // 5. Lossless HD video remux + new dubbed AAC track -> final MP4
            onProgress(DubbingProgress.RenderingVideo)
            val outputMp4 = File(
                VideoMediaHelper.getDubbedVideosDir(context),
                "dubbed_${System.currentTimeMillis()}.mp4"
            )
            muxVideoWithNewAudio(sourceVideoPath, mixedAudioFile.absolutePath, outputMp4)
            outputMp4
        } finally {
            tempFiles.forEach { runCatching { it.delete() } }
        }
    }

    private data class PlacedAudioClip(
        val startSample: Int,
        val pcm: ShortArray
    )

    private suspend fun synthesizeSegments(
        segments: List<DubSegment>,
        language: DubLanguage,
        voiceStyle: VoiceStyle,
        tempFiles: MutableList<File>,
        onProgress: (DubbingProgress) -> Unit
    ): List<PlacedAudioClip> {
        val initResult = CompletableDeferred<Boolean>()
        var ttsRef: TextToSpeech? = null
        ttsRef = TextToSpeech(context.applicationContext) { status ->
            initResult.complete(status == TextToSpeech.SUCCESS)
        }

        val ready = withTimeout(10_000L) { initResult.await() }
        val tts = ttsRef ?: throw IllegalStateException("تعذر تهيئة محرك النطق على الجهاز.")
        if (!ready) {
            runCatching { tts.shutdown() }
            throw IllegalStateException("محرك النطق (TTS) غير مفعل على هذا الجهاز. قم بتفعيله من الإعدادات.")
        }

        val clips = mutableListOf<PlacedAudioClip>()
        try {
            segments.forEachIndexed { index, seg ->
                coroutineContext.ensureActive()
                onProgress(DubbingProgress.Synthesizing(index + 1, segments.size))
                val text = seg.translatedText.trim()
                if (text.isEmpty()) return@forEachIndexed

                val wavFile = File(context.cacheDir, "tts_seg_${seg.id}_${System.currentTimeMillis()}.wav")
                tempFiles.add(wavFile)

                applyVoiceParams(tts, language, voiceStyle, seg.speakerGender, voiceStyle.baseSpeed)
                synthesizeToWav(tts, text, wavFile, "seg_${seg.id}_pass1")

                var pcm = readWavToMono44k(wavFile)
                val targetSlotSamples = ((seg.durationMs * TARGET_SAMPLE_RATE) / 1000L).toInt()
                    .coerceAtLeast(TARGET_SAMPLE_RATE / 2)

                // Auto-calibrate speaking rate if dubbed line exceeds its video slot significantly
                if (pcm.size > (targetSlotSamples * 1.18f).toInt()) {
                    val ratio = (pcm.size.toFloat() / targetSlotSamples.toFloat()).coerceIn(1.1f, 1.48f)
                    val adjustedSpeed = (voiceStyle.baseSpeed * ratio).coerceAtMost(1.55f)
                    applyVoiceParams(tts, language, voiceStyle, seg.speakerGender, adjustedSpeed)
                    synthesizeToWav(tts, text, wavFile, "seg_${seg.id}_pass2")
                    pcm = readWavToMono44k(wavFile)
                }

                if (pcm.isNotEmpty()) {
                    val startSample = ((seg.startMs * TARGET_SAMPLE_RATE) / 1000L).toInt().coerceAtLeast(0)
                    clips.add(PlacedAudioClip(startSample = startSample, pcm = pcm))
                }
            }
        } finally {
            runCatching {
                tts.stop()
                tts.shutdown()
            }
        }

        return clips
    }

    private suspend fun synthesizeToWav(
        tts: TextToSpeech,
        text: String,
        outFile: File,
        utteranceId: String
    ) {
        val done = CompletableDeferred<Boolean>()
        tts.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
            override fun onStart(id: String?) {}
            override fun onDone(id: String?) {
                if (id == utteranceId && !done.isCompleted) done.complete(true)
            }

            @Deprecated("Deprecated in Java")
            override fun onError(id: String?) {
                if (id == utteranceId && !done.isCompleted) done.complete(false)
            }

            override fun onError(id: String?, errorCode: Int) {
                if (id == utteranceId && !done.isCompleted) done.complete(false)
            }
        })

        val params = Bundle().apply {
            putString(TextToSpeech.Engine.KEY_PARAM_UTTERANCE_ID, utteranceId)
        }
        val queued = tts.synthesizeToFile(text, params, outFile, utteranceId)
        if (queued == TextToSpeech.SUCCESS) {
            runCatching { withTimeout(20_000L) { done.await() } }
        }
    }

    private fun applyVoiceParams(
        tts: TextToSpeech,
        language: DubLanguage,
        voiceStyle: VoiceStyle,
        speakerGender: String,
        speed: Float
    ) {
        val requestedLocale = language.toLocale()
        val availability = tts.isLanguageAvailable(requestedLocale)
        when {
            availability >= TextToSpeech.LANG_AVAILABLE -> tts.language = requestedLocale
            language.localeTag.startsWith("ar") -> {
                val arFallback = listOf(Locale("ar"), Locale("ar", "SA"), Locale("ar", "EG"))
                    .firstOrNull { tts.isLanguageAvailable(it) >= TextToSpeech.LANG_AVAILABLE }
                if (arFallback != null) tts.language = arFallback
            }
            else -> {
                val baseLang = Locale(requestedLocale.language)
                if (tts.isLanguageAvailable(baseLang) >= TextToSpeech.LANG_AVAILABLE) {
                    tts.language = baseLang
                }
            }
        }

        val genderOffset = if (voiceStyle.autoGenderPitch) {
            if (speakerGender.equals("female", ignoreCase = true)) 0.18f else -0.09f
        } else {
            0f
        }
        tts.setPitch((voiceStyle.basePitch + genderOffset).coerceIn(0.65f, 1.45f))
        tts.setSpeechRate(speed.coerceIn(0.75f, 1.6f))
    }

    private fun readWavToMono44k(wavFile: File): ShortArray {
        if (!wavFile.exists() || wavFile.length() < 44L) return ShortArray(0)
        val bytes = wavFile.readBytes()
        val bb = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)

        if (bytes.size < 44) return ShortArray(0)
        var offset = 12
        var channels = 1
        var sampleRate = 22050
        var bitsPerSample = 16
        var dataStart = -1
        var dataSize = 0

        while (offset + 8 <= bytes.size) {
            val chunkId = String(bytes, offset, 4, Charsets.US_ASCII)
            val chunkSize = bb.getInt(offset + 4)
            val chunkDataPos = offset + 8
            when (chunkId) {
                "fmt " -> {
                    if (chunkDataPos + 16 <= bytes.size) {
                        channels = bb.getShort(chunkDataPos + 2).toInt().coerceAtLeast(1)
                        sampleRate = bb.getInt(chunkDataPos + 4).coerceAtLeast(8000)
                        bitsPerSample = bb.getShort(chunkDataPos + 14).toInt()
                    }
                }
                "data" -> {
                    dataStart = chunkDataPos
                    dataSize = min(chunkSize, bytes.size - chunkDataPos).coerceAtLeast(0)
                    break
                }
            }
            offset = chunkDataPos + chunkSize + (chunkSize % 2)
        }

        if (dataStart < 0 || dataSize <= 0 || bitsPerSample != 16) return ShortArray(0)

        val frameCount = dataSize / (2 * channels)
        val monoSource = ShortArray(frameCount)
        var pos = dataStart
        for (i in 0 until frameCount) {
            var sum = 0
            for (c in 0 until channels) {
                if (pos + 1 < bytes.size) {
                    sum += bb.getShort(pos).toInt()
                    pos += 2
                }
            }
            monoSource[i] = (sum / channels).toShort()
        }

        return resampleMono(monoSource, sampleRate, TARGET_SAMPLE_RATE)
    }

    private fun decodeOriginalAudioToMono44k(videoPath: String, targetSamples: Int): ShortArray {
        val output = ShortArray(targetSamples)
        val extractor = MediaExtractor()
        var decoder: MediaCodec? = null

        try {
            extractor.setDataSource(videoPath)
            var audioTrack = -1
            var format: MediaFormat? = null
            for (i in 0 until extractor.trackCount) {
                val f = extractor.getTrackFormat(i)
                if (f.getString(MediaFormat.KEY_MIME).orEmpty().startsWith("audio/")) {
                    audioTrack = i
                    format = f
                    break
                }
            }
            if (audioTrack == -1 || format == null) return output

            extractor.selectTrack(audioTrack)
            val mime = format.getString(MediaFormat.KEY_MIME) ?: return output
            var srcSampleRate = format.getInteger(MediaFormat.KEY_SAMPLE_RATE)
            var srcChannels = format.getInteger(MediaFormat.KEY_CHANNEL_COUNT).coerceAtLeast(1)

            decoder = MediaCodec.createDecoderByType(mime)
            decoder.configure(format, null, null, 0)
            decoder.start()

            val decodedChunks = ArrayList<ShortArray>()
            var totalDecodedFrames = 0
            val info = MediaCodec.BufferInfo()
            var inputDone = false
            var outputDone = false
            val maxSourceFrames = ((targetSamples.toLong() * srcSampleRate) / TARGET_SAMPLE_RATE).toInt() + srcSampleRate

            while (!outputDone) {
                if (!inputDone) {
                    val inIdx = decoder.dequeueInputBuffer(10_000)
                    if (inIdx >= 0) {
                        val inBuf = decoder.getInputBuffer(inIdx)!!
                        val sampleSize = extractor.readSampleData(inBuf, 0)
                        if (sampleSize < 0 || totalDecodedFrames >= maxSourceFrames) {
                            decoder.queueInputBuffer(inIdx, 0, 0, 0L, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                            inputDone = true
                        } else {
                            decoder.queueInputBuffer(inIdx, 0, sampleSize, extractor.sampleTime, 0)
                            extractor.advance()
                        }
                    }
                }

                val outIdx = decoder.dequeueOutputBuffer(info, 10_000)
                when {
                    outIdx == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> {
                        val newFmt = decoder.outputFormat
                        if (newFmt.containsKey(MediaFormat.KEY_SAMPLE_RATE)) {
                            srcSampleRate = newFmt.getInteger(MediaFormat.KEY_SAMPLE_RATE)
                        }
                        if (newFmt.containsKey(MediaFormat.KEY_CHANNEL_COUNT)) {
                            srcChannels = newFmt.getInteger(MediaFormat.KEY_CHANNEL_COUNT).coerceAtLeast(1)
                        }
                    }
                    outIdx >= 0 -> {
                        val outBuf = decoder.getOutputBuffer(outIdx)
                        if (outBuf != null && info.size > 0) {
                            outBuf.position(info.offset)
                            outBuf.limit(info.offset + info.size)
                            val shortBuf = outBuf.order(ByteOrder.LITTLE_ENDIAN).asShortBuffer()
                            val sampleCount = shortBuf.remaining()
                            val frames = sampleCount / srcChannels
                            val chunk = ShortArray(frames)
                            for (fIdx in 0 until frames) {
                                var acc = 0
                                for (c in 0 until srcChannels) {
                                    acc += shortBuf.get().toInt()
                                }
                                chunk[fIdx] = (acc / srcChannels).toShort()
                            }
                            decodedChunks.add(chunk)
                            totalDecodedFrames += frames
                        }
                        decoder.releaseOutputBuffer(outIdx, false)
                        if ((info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0) {
                            outputDone = true
                        }
                    }
                }
            }

            if (totalDecodedFrames == 0) return output
            val flatSource = ShortArray(totalDecodedFrames)
            var cursor = 0
            for (chunk in decodedChunks) {
                System.arraycopy(chunk, 0, flatSource, cursor, chunk.size)
                cursor += chunk.size
            }
            val resampled = resampleMono(flatSource, srcSampleRate, TARGET_SAMPLE_RATE)
            val copyLen = min(resampled.size, output.size)
            System.arraycopy(resampled, 0, output, 0, copyLen)
            return output
        } catch (e: Exception) {
            Log.w(TAG, "Original audio decode fallback to silent bed", e)
            return output
        } finally {
            runCatching { decoder?.stop() }
            runCatching { decoder?.release() }
            runCatching { extractor.release() }
        }
    }

    private fun mixWithAutoDucking(
        originalPcm: ShortArray,
        clips: List<PlacedAudioClip>,
        originalVolume: Float,
        dubbedVolume: Float
    ): ShortArray {
        val total = originalPcm.size
        val dubBus = FloatArray(total)
        val speechActive = BooleanArray(total)

        // Place dubbed voice clips cleanly without overlapping previous speech
        var lastSpeechEnd = 0
        for (clip in clips.sortedBy { it.startSample }) {
            val start = clip.startSample.coerceAtLeast(lastSpeechEnd)
            if (start >= total) continue
            val len = min(clip.pcm.size, total - start)
            for (i in 0 until len) {
                dubBus[start + i] += clip.pcm[i].toFloat() * dubbedVolume
                speechActive[start + i] = true
            }
            lastSpeechEnd = start + len + (TARGET_SAMPLE_RATE / 12) // 80ms natural breathing gap
        }

        // Smooth ducking envelope (150ms attack/release ramp)
        val result = ShortArray(total)
        val rampStep = 1f / (TARGET_SAMPLE_RATE * 0.15f)
        val idleBgGain = (originalVolume * 1.8f).coerceIn(originalVolume, 0.85f)
        var currentBgGain = idleBgGain

        for (i in 0 until total) {
            val targetGain = if (speechActive[i]) originalVolume else idleBgGain
            currentBgGain = when {
                currentBgGain > targetGain -> (currentBgGain - rampStep).coerceAtLeast(targetGain)
                currentBgGain < targetGain -> (currentBgGain + rampStep).coerceAtMost(targetGain)
                else -> targetGain
            }
            val mixed = originalPcm[i].toFloat() * currentBgGain + dubBus[i]
            // Soft limiter to prevent digital harshness/clipping
            val normalized = mixed / 32767.0
            val limited = if (kotlin.math.abs(normalized) > 0.92) {
                tanh(normalized) * 32767.0
            } else {
                mixed.toDouble()
            }
            result[i] = limited.roundToInt().coerceIn(Short.MIN_VALUE.toInt(), Short.MAX_VALUE.toInt()).toShort()
        }
        return result
    }

    private fun resampleMono(input: ShortArray, srcRate: Int, dstRate: Int): ShortArray {
        if (input.isEmpty() || srcRate == dstRate) return input
        val ratio = srcRate.toDouble() / dstRate.toDouble()
        val outLen = (input.size / ratio).toInt().coerceAtLeast(1)
        val out = ShortArray(outLen)
        for (i in 0 until outLen) {
            val srcPos = i * ratio
            val idx0 = srcPos.toInt().coerceIn(0, input.lastIndex)
            val idx1 = (idx0 + 1).coerceIn(0, input.lastIndex)
            val frac = srcPos - idx0
            val sample = input[idx0] * (1.0 - frac) + input[idx1] * frac
            out[i] = sample.roundToInt().toShort()
        }
        return out
    }

    private fun encodeMonoPcmToM4a(pcm: ShortArray, outM4a: File) {
        val format = MediaFormat.createAudioFormat(MediaFormat.MIMETYPE_AUDIO_AAC, TARGET_SAMPLE_RATE, 1).apply {
            setInteger(MediaFormat.KEY_AAC_PROFILE, MediaCodecInfo.CodecProfileLevel.AACObjectLC)
            setInteger(MediaFormat.KEY_BIT_RATE, TARGET_BIT_RATE)
            setInteger(MediaFormat.KEY_MAX_INPUT_SIZE, 16 * 1024)
        }

        val encoder = MediaCodec.createEncoderByType(MediaFormat.MIMETYPE_AUDIO_AAC)
        encoder.configure(format, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
        encoder.start()

        var muxer: MediaMuxer? = null
        var muxTrack = -1
        var muxStarted = false

        try {
            muxer = MediaMuxer(outM4a.absolutePath, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)
            val bufferInfo = MediaCodec.BufferInfo()
            var sampleOffset = 0
            var inputDone = false
            var outputDone = false
            val chunkSamples = 1024

            while (!outputDone) {
                if (!inputDone) {
                    val inIdx = encoder.dequeueInputBuffer(10_000)
                    if (inIdx >= 0) {
                        val inBuf = encoder.getInputBuffer(inIdx)!!
                        inBuf.clear()
                        if (sampleOffset >= pcm.size) {
                            val eosPtsUs = (sampleOffset.toLong() * 1_000_000L) / TARGET_SAMPLE_RATE
                            encoder.queueInputBuffer(inIdx, 0, 0, eosPtsUs, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                            inputDone = true
                        } else {
                            val count = min(chunkSamples, pcm.size - sampleOffset)
                            val byteBuf = ByteBuffer.allocate(count * 2).order(ByteOrder.LITTLE_ENDIAN)
                            for (i in 0 until count) {
                                byteBuf.putShort(pcm[sampleOffset + i])
                            }
                            byteBuf.flip()
                            inBuf.put(byteBuf)
                            val ptsUs = (sampleOffset.toLong() * 1_000_000L) / TARGET_SAMPLE_RATE
                            encoder.queueInputBuffer(inIdx, 0, count * 2, ptsUs, 0)
                            sampleOffset += count
                        }
                    }
                }

                val outIdx = encoder.dequeueOutputBuffer(bufferInfo, 10_000)
                when {
                    outIdx == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> {
                        if (!muxStarted) {
                            muxTrack = muxer.addTrack(encoder.outputFormat)
                            muxer.start()
                            muxStarted = true
                        }
                    }
                    outIdx >= 0 -> {
                        val outBuf = encoder.getOutputBuffer(outIdx)
                        if (outBuf != null && bufferInfo.size > 0 &&
                            (bufferInfo.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG) == 0 &&
                            muxStarted
                        ) {
                            outBuf.position(bufferInfo.offset)
                            outBuf.limit(bufferInfo.offset + bufferInfo.size)
                            muxer.writeSampleData(muxTrack, outBuf, bufferInfo)
                        }
                        encoder.releaseOutputBuffer(outIdx, false)
                        if ((bufferInfo.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0) {
                            outputDone = true
                        }
                    }
                }
            }
        } finally {
            runCatching { encoder.stop() }
            runCatching { encoder.release() }
            if (muxStarted) runCatching { muxer?.stop() }
            runCatching { muxer?.release() }
        }
    }

    private fun muxVideoWithNewAudio(sourceVideoPath: String, dubbedAudioPath: String, outputMp4: File) {
        val videoExtractor = MediaExtractor()
        val audioExtractor = MediaExtractor()
        var muxer: MediaMuxer? = null

        try {
            videoExtractor.setDataSource(sourceVideoPath)
            audioExtractor.setDataSource(dubbedAudioPath)

            var videoTrackSrc = -1
            var videoFormat: MediaFormat? = null
            for (i in 0 until videoExtractor.trackCount) {
                val f = videoExtractor.getTrackFormat(i)
                if (f.getString(MediaFormat.KEY_MIME).orEmpty().startsWith("video/")) {
                    videoTrackSrc = i
                    videoFormat = f
                    break
                }
            }

            var audioTrackSrc = -1
            var audioFormat: MediaFormat? = null
            for (i in 0 until audioExtractor.trackCount) {
                val f = audioExtractor.getTrackFormat(i)
                if (f.getString(MediaFormat.KEY_MIME).orEmpty().startsWith("audio/")) {
                    audioTrackSrc = i
                    audioFormat = f
                    break
                }
            }

            if (videoTrackSrc == -1 || videoFormat == null) {
                throw IllegalStateException("لم يتم العثور على مسار فيديو صالح للدمج.")
            }
            if (audioTrackSrc == -1 || audioFormat == null) {
                throw IllegalStateException("فشل إنشاء المسار الصوتي المدبلج.")
            }

            muxer = MediaMuxer(outputMp4.absolutePath, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)

            // Preserve original video rotation (important for portrait Reels/TikTok videos)
            val retriever = MediaMetadataRetriever()
            try {
                retriever.setDataSource(sourceVideoPath)
                val rotation = retriever.extractMetadata(
                    MediaMetadataRetriever.METADATA_KEY_VIDEO_ROTATION
                )?.toIntOrNull() ?: 0
                if (rotation in listOf(0, 90, 180, 270)) {
                    muxer.setOrientationHint(rotation)
                }
            } catch (_: Exception) {
            } finally {
                runCatching { retriever.release() }
            }

            val videoTrackDst = muxer.addTrack(videoFormat)
            val audioTrackDst = muxer.addTrack(audioFormat)
            muxer.start()

            val buffer = ByteBuffer.allocate(512 * 1024)
            val info = MediaCodec.BufferInfo()

            // Copy video track losslessly
            videoExtractor.selectTrack(videoTrackSrc)
            while (true) {
                val size = videoExtractor.readSampleData(buffer, 0)
                if (size < 0) break
                info.offset = 0
                info.size = size
                info.presentationTimeUs = videoExtractor.sampleTime
                info.flags = videoExtractor.sampleFlags
                muxer.writeSampleData(videoTrackDst, buffer, info)
                videoExtractor.advance()
            }

            // Copy dubbed AAC audio track
            audioExtractor.selectTrack(audioTrackSrc)
            while (true) {
                val size = audioExtractor.readSampleData(buffer, 0)
                if (size < 0) break
                info.offset = 0
                info.size = size
                info.presentationTimeUs = audioExtractor.sampleTime
                info.flags = audioExtractor.sampleFlags
                muxer.writeSampleData(audioTrackDst, buffer, info)
                audioExtractor.advance()
            }
        } finally {
            runCatching { muxer?.stop() }
            runCatching { muxer?.release() }
            runCatching { videoExtractor.release() }
            runCatching { audioExtractor.release() }
        }
    }
}
